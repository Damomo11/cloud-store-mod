#!/usr/bin/env python3
"""Exercise real warehouse HTTP/login code against a local HTTPS fixture, without Minecraft."""
from pathlib import Path
import os
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import json
import gzip
import ssl
import subprocess
import threading
import time
import urllib.parse

root = Path(__file__).resolve().parent
work = root / 'build/login-test'
work.mkdir(parents=True, exist_ok=True)
subprocess.run(['openssl', 'req', '-x509', '-newkey', 'rsa:2048', '-nodes', '-days', '1',
                '-subj', '/CN=localhost', '-addext', 'subjectAltName=DNS:localhost',
                '-keyout', str(work / 'key.pem'), '-out', str(work / 'cert.pem')],
               check=True, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
subprocess.run(['openssl', 'pkcs12', '-export', '-inkey', str(work / 'key.pem'),
                '-in', str(work / 'cert.pem'), '-out', str(work / 'trust.p12'),
                '-passout', 'pass:fixture-only'], check=True)


class Handler(BaseHTTPRequestHandler):
    sessions = {}
    domain_cookie = ''
    mode = 'normal'
    requests = []
    failures = 0
    bridge_requests = []
    order_bodies = []

    def log_message(self, *_):
        pass

    def handle(self):
        try:
            super().handle()
        except (BrokenPipeError, ConnectionResetError, ssl.SSLError):
            pass  # Expected when the client cancels a background inventory request.

    def do_POST(self):
        self.handle_api()

    def do_GET(self):
        self.handle_api()

    def handle_api(self):
        cls = type(self)
        if self.path.startswith('http://'):
            target = urllib.parse.urlsplit(self.path)
            self.path = target.path + ('?' + target.query if target.query else '')
            if target.hostname == 'tslmc.cc.cd' and cls.mode in ('domain-down', 'both-down'):
                self.close_connection = True
                return
            if target.hostname == 'tslmc.cc.cd' and cls.mode == 'gateway-down':
                self.send_error(502)
                return
            if target.hostname == '106.15.65.173' and self.path == '/api/me' and cls.mode == 'both-down':
                self.reply({'ok': False, 'error': 'anonymous probe rejected'}, status=401)
                return
            if target.hostname == '106.15.65.173' and self.headers.get('Cookie') == cls.domain_cookie:
                cls.requests.append('LEAKED_DOMAIN_COOKIE')
        raw = self.rfile.read(int(self.headers.get('Content-Length', 0)))
        body = json.loads(raw) if raw else {}
        if self.path == '/bridge/restock':
            session = self.headers.get('Authorization', '').removeprefix('Bearer cs_sid=')
            if self.headers.get('Cookie') or cls.sessions.get(session) != 'FixturePlayer':
                self.reply({'ok': False, 'error': 'invalid reminder authentication'}, status=401)
                return
            cls.bridge_requests.append(body)
            self.reply({'ok': True, 'message': 'fixture reminder accepted'}, sid='untrusted-bridge-cookie')
            return
        if self.path == '/api/compressed':
            self.reply({'ok': True, 'value': 'compressed inventory'}, compressed=True)
            return
        if self.path == '/api/oversized':
            self.reply({'ok': True, 'value': 'x' * 12_000_001}, compressed=True)
            return
        if self.path == '/api/slow-body':
            body = b'{"ok":true}'
            self.send_response(200)
            self.send_header('Content-Length', str(len(body)))
            self.end_headers()
            self.wfile.flush()
            time.sleep(2)
            try:
                self.wfile.write(body)
            except (BrokenPipeError, ssl.SSLError):
                pass
            return
        if self.path.startswith('/api/control/'):
            cls.mode = self.path.rsplit('/', 1)[-1]
            if cls.mode == 'cart':
                cls.cart = body
                cls.order_bodies = []
            cls.requests = []
            cls.failures = 0
            self.reply({'ok': True})
            return
        if self.path == '/api/requests':
            self.reply({'ok': True, 'requests': cls.requests, 'bridgeRequests': cls.bridge_requests, 'orderBodies': cls.order_bodies,
                        'domainSession': bool(cls.domain_cookie)})
            return
        cls.requests.append(self.command + ' ' + self.path)
        cookie = self.headers.get('Cookie', '')
        sid = cookie.removeprefix('cs_sid=')
        if sid not in cls.sessions:
            sid = 'fixture' + str(len(cls.sessions))
            cls.sessions[sid] = None
        if self.path == '/api/me':
            if cls.mode == 'site-down':
                self.reply({'ok': False, 'error': 'offline'}, status=503)
                return
            if cls.mode == 'bad-profile':
                self.reply({'ok': True}, sid)
                return
            if cls.mode == 'slow-me':
                time.sleep(1)
            if cls.mode == 'expired':
                cls.mode = 'normal'
                cls.sessions[sid] = None
            if cls.mode == 'unauthorized':
                cls.mode = 'normal'
                self.reply({'ok': False, 'error': 'expired'}, sid, 401)
                return
            user = cls.sessions[sid]
            if cls.mode == 'wrong-user':
                user = 'AnotherPlayer'
                cls.mode = 'normal'
            data = {'ok': True, 'loggedIn': user is not None, 'owners': [{'ownerUuid': 'fixture-owner', 'label': 'Fixture', 'type': 'personal'},
                                                                      {'ownerUuid': 'vault:demo', 'label': '仓库:Demo', 'type': 'custom'}],
                    'defaultOwnerUuid': 'fixture-owner', 'botName': 'FixtureBot'}
            if user:
                data['user'] = {'username': user, 'uuid': 'fixture-owner', 'isAdmin': False}
            if cls.mode == 'cart':
                data['ownActive'] = cls.cart.get('active')
                data['defaultOwnerUuid'] = cls.cart.get('owner', 'fixture-owner')
            self.reply(data, sid)
        elif self.path == '/api/login/challenge' and self.command == 'POST':
            if cls.mode == 'failure':
                cls.failures += 1
                self.reply({'ok': False, 'error': 'fixture unavailable'}, sid, 503)
            else:
                self.reply({'ok': True, 'command': '/msg FixtureBot 登录 123456'}, sid)
        elif self.path == '/api/login/challenge':
            if cls.mode == 'pending':
                self.reply({'ok': True, 'status': 'pending'}, sid)
            else:
                cls.sessions[sid] = 'FixturePlayer'
                if self.headers.get('Host') == 'tslmc.cc.cd:25555':
                    cls.domain_cookie = 'cs_sid=' + sid
                self.reply({'ok': True, 'status': 'approved'}, sid)
        elif self.path == '/api/logout':
            cls.sessions[sid] = None
            self.reply({'ok': True}, sid, 401 if cls.mode == 'logout-expired' else 200)
        elif self.path == '/api/inventory/query' and cls.mode == 'compact':
            self.reply({'ok': True, 'stockOnly': True, 'requests': [{'itemId': r['item'], 'amount': r['amount']} for r in body['items']], 'allocated': [], 'shortages': [], 'craft': []}, sid)
        elif self.path == '/api/inventory/details' and cls.mode == 'compact':
            self.reply({'ok': True, 'items': [{'itemKey': 'fixture-item', 'itemId': 'minecraft:stone', 'metaJson': '{"components":[]}', 'detailsVersion': 'v1', 'shulkerContents': []}]}, sid)
        elif self.path.startswith('/api/inventory?'):
            if cls.mode == 'inventory-down':
                self.send_error(502)
                return
            if cls.mode == 'forbidden':
                self.send_error(403)
                return
            if cls.mode == 'delta':
                self.reply({'ok': True, 'format': 2, 'ownerUuid': 'fixture-owner', 'delta': True, 'baseRevision': 'good',
                            'revision': 'next', 'removed': [], 'stats': {'totalAmount': 9, 'reservedAmount': 1},
                            'items': [{'itemKey': 'minecraft:stone|a1b2c345', 'itemId': 'minecraft:stone', 'loose': 8, 'boxed': 4}]}, sid)
                return
            if cls.mode in ('stock', 'empty', 'missing', 'wrong-owner', 'partial', 'bad-count', 'bad-delta', 'bad-unchanged'):
                owner = urllib.parse.parse_qs(urllib.parse.urlsplit(self.path).query)['owner'][0]
                data = {'ok': True, 'format': 2, 'ownerUuid': owner, 'revision': 'good',
                        'items': [{'itemKey': 'minecraft:stone|a1b2c345', 'itemId': 'minecraft:stone', 'loose': 14, 'boxed': 90}],
                        'stats': {'totalAmount': 16, 'reservedAmount': 2}}
                if cls.mode == 'empty':
                    data.update(revision='zero', items=[], stats={'totalAmount': 0, 'reservedAmount': 0})
                if cls.mode == 'missing':
                    del data['items']
                if cls.mode == 'wrong-owner':
                    data['ownerUuid'] = 'other'
                if cls.mode == 'partial':
                    data['items'] = []
                if cls.mode == 'bad-count':
                    data['items'].append({'itemKey': 'bad', 'itemId': 'minecraft:dirt', 'boxed': -1})
                if cls.mode == 'bad-delta':
                    data.update(delta=True, baseRevision='different', revision='new', removed=[], items=[])
                if cls.mode == 'bad-unchanged':
                    data = {'ok': True, 'ownerUuid': owner, 'unchanged': True, 'revision': 'different'}
                self.reply(data, sid)
                return
            if cls.mode == 'compact':
                if 'since=r1' in self.path:
                    self.reply({'ok': True, 'ownerUuid': 'fixture-owner', 'unchanged': True, 'revision': 'r1'}, sid, compressed=True)
                else:
                    self.reply({'ok': True, 'ownerUuid': 'fixture-owner', 'format': 2, 'revision': 'r1', 'items': [{'itemKey': 'fixture-item', 'itemId': 'minecraft:stone', 'displayName': 'Stone', 'loose': 32, 'boxed': 128, 'detailsVersion': 'v1', 'detailsPending': True}]}, sid, compressed=True)
                return
            if cls.mode == 'slow-inventory':
                time.sleep(2)
            self.reply({'ok': True, 'items': [{'itemKey': 'fixture-item', 'itemId': 'minecraft:stone',
                                             'displayName': 'Stone', 'available': 64}]}, sid, compressed=True)
        elif self.path in ('/api/action/withdraw', '/api/action/withdraw-deposit', '/api/action/withdraw/plan'):
            cls.order_bodies.append(json.dumps(body,separators=(',',':')))
            if not cls.sessions[sid]:
                self.reply({'ok': False, 'error': 'not authenticated'}, sid, 401)
            elif body.get('ownerUuid') != 'fixture-owner' or not body.get('items'):
                self.reply({'ok': False, 'error': 'invalid order'}, sid, 400)
            elif cls.mode == 'insufficient':
                self.reply({'ok': False, 'error': '库存不足'}, sid, 409)
            elif cls.mode == 'lost-receipt':
                self.send_error(504)
            elif cls.mode == 'cart':
                if not self.path.endswith('/plan') or body.get('targetUsername'):
                    self.reply({'ok': False, 'error': 'Only self previews are allowed'}, sid, 400)
                else:
                    self.reply(self.cart_plan(body['items'], cls.cart), sid)
            else:
                self.reply({'ok': True, 'message': 'fixture order accepted'}, sid)
        else:
            self.reply({'ok': False, 'error': 'unexpected route'}, sid, 404)

    @staticmethod
    def cart_plan(items, config):
        result = dict(ok=True, owner={'uuid': 'fixture-owner'}, ownActive=config.get('active'),
                      requests=[], allocated=[], shortages=[], craft=[])
        totals = {}
        for entry in items:
            item = entry.get('item', 'minecraft:stone')
            row = dict(itemId=item, displayName=item, amount=entry['amount'])
            if 'itemKey' in entry:
                row.update(itemKey=entry['itemKey'], nbtJson='null',
                           metaJson='{"components":[1]}' if config.get('variant') else '{"metadata":0,"components":[]}')
            result['requests'].append(row)
            totals[item] = totals.get(item, 0) + entry['amount']
        for item, amount in totals.items():
            allocated = min(config.get('stock', {}).get(item, 0), amount)
            if allocated:
                result['allocated'].append(dict(itemId=item, amount=allocated))
            if amount == allocated:
                continue
            result['shortages'].append(dict(itemId=item, requested=amount, allocated=allocated, missing=amount-allocated))
            craft = dict(itemId=item, amount=amount-allocated)
            if item == 'minecraft:diamond_ore':
                craft.update(status='unsupported', reason='no_recipe')
            else:
                inputs = [{'name': 'oak_planks', 'quantity': 6}] if item == 'minecraft:oak_stairs' else []
                craft.update(status='planned', ownerUuid='fixture-owner', plan={'inventoryUses': inputs})
            result['craft'].append(craft)
        result.update(config.get('override', {}))
        return result

    def reply(self, data, sid=None, status=200, compressed=False):
        body = json.dumps(data).encode()
        if compressed:
            if 'gzip' not in self.headers.get('Accept-Encoding', ''):
                raise AssertionError('Client did not request compression')
            body = gzip.compress(body)
        self.send_response(status)
        self.send_header('Content-Type', 'application/json')
        self.send_header('Content-Length', str(len(body)))
        if compressed:
            self.send_header('Content-Encoding', 'gzip')
        if sid:
            self.send_header('Set-Cookie', f'cs_sid={sid}; HttpOnly; Path=/; Max-Age=2592000')
        self.end_headers()
        try:
            self.wfile.write(body)
        except (BrokenPipeError, ConnectionResetError, ssl.SSLError):
            pass


server = ThreadingHTTPServer(('127.0.0.1', 0), Handler)
context = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
context.load_cert_chain(work / 'cert.pem', work / 'key.pem')
server.socket = context.wrap_socket(server.socket, server_side=True)
threading.Thread(target=server.serve_forever, daemon=True).start()
http_server = ThreadingHTTPServer(('127.0.0.1', 0), Handler)
threading.Thread(target=http_server.serve_forever, daemon=True).start()
java = Path.home() / 'Library/Application Support/PrismLauncher/java/java-runtime-epsilon/bin'
target = os.environ.get('HUB_MC_TARGET', '26.3')
compiled = root / ('build' if target == '26.3' else 'build/26.1.2')
classpath = str(compiled / 'classes') + ':' + next(
    value for value in (compiled / 'classpath.txt').read_text().strip().split(':')
    if '/gson/' in value)
sources = [root / 'src/main/java/dev/cloudflight' / name for name in
           ('HubWarehouse.java', 'WarehouseArea.java', 'HubCloudApi.java', 'HubBuildStore.java', 'HubCloudSettings.java', 'HubCartCraft.java',
            'HubCraftReply.java', 'building/BuildMaterialPlan.java', 'building/BuildCraftDependencies.java')]
sources.extend(sorted((root / 'src/test/login').rglob('*.java')))
sources.append(root / 'tests/WarehouseImportTest.java')
classes = work / 'classes'
classes.mkdir(exist_ok=True)
try:
    subprocess.run([str(java / 'javac'), '--release', '25', '-encoding', 'UTF-8',
                    '-cp', classpath, '-d', str(classes), *map(str, sources)], check=True)
    subprocess.run([str(java / 'java'), '-Djavax.net.ssl.trustStore=' + str(work / 'trust.p12'),
                    '-Djavax.net.ssl.trustStorePassword=fixture-only', '-cp', str(classes) + ':' + classpath,
                    'dev.cloudflight.WarehouseLoginTest', f'https://localhost:{server.server_port}',
                    f'http://127.0.0.1:{http_server.server_port}'], check=True)
    subprocess.run([str(java / 'java'), '-Djavax.net.ssl.trustStore=' + str(work / 'trust.p12'),
                    '-Djavax.net.ssl.trustStorePassword=fixture-only', '-cp', str(classes) + ':' + classpath,
                    'dev.cloudflight.WarehouseImportTest', f'https://localhost:{server.server_port}'], check=True)
    subprocess.run([str(java / 'java'), '-cp', str(classes) + ':' + classpath,
                    'dev.cloudflight.WarehouseReceiptTest'], check=True)
    subprocess.run([str(java / 'java'), '-Djavax.net.ssl.trustStore=' + str(work / 'trust.p12'),
                    '-Djavax.net.ssl.trustStorePassword=fixture-only', '-cp', str(classes) + ':' + classpath,
                    'dev.cloudflight.WarehouseCartCraftTest', f'https://localhost:{server.server_port}'], check=True)
finally:
    server.shutdown()
    http_server.shutdown()
