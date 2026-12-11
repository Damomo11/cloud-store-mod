#!/usr/bin/env python3
"""Offline mod catalog, desktop UI and exit installer tests. Never publishes or launches Minecraft."""
import argparse
import hashlib
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import io
import json
import os
from pathlib import Path
import shutil
import ssl
import subprocess
import sys
import tarfile
import tempfile
import threading
import time
from zipfile import ZipFile

from test_targets import ROOT, TARGETS, compiled_target

JAVA = Path.home() / 'Library/Application Support/PrismLauncher/java/java-runtime-epsilon/bin'
PRISM = Path.home() / 'Library/Application Support/PrismLauncher/instances/Minecraft 26.3(1)/.minecraft/mods'
SRC = ROOT / 'src/main/java/dev/cloudflight'
FIXTURES = ROOT / 'tests/fixtures'
CONFIG = json.loads((ROOT / 'mods-catalog-26.3.json').read_text(encoding='utf-8'))['mods']


def sha(data):
    return hashlib.sha256(data).hexdigest()


def jar(mod_id, version, game='26.3', nested=None, extra=b''):
    stream = io.BytesIO()
    with ZipFile(stream, 'w') as archive:
        metadata = {'id': mod_id, 'version': version, 'depends': {'minecraft': game}}
        if nested is not None:
            path = 'META-INF/jars/litematica-printer-EMT-26.3-inner.jar'
            metadata['jars'] = [{'file': path}]
            archive.writestr(path, nested)
        archive.writestr('fabric.mod.json', json.dumps(metadata))
        if extra:
            archive.writestr('fixture.txt', extra)
    return stream.getvalue()


def synthetic_source(work):
    source = work / 'synthetic-mods'
    source.mkdir()
    for row in CONFIG:
        nested = jar(row['id'], row['version']) if row['id'] != row.get('packageId', row['id']) else None
        (source / row['filePattern']).write_bytes(jar(row.get('packageId', row['id']), row['version'], nested=nested))
    return source


def stage(work, source):
    command = [sys.executable, ROOT / 'publish-mod-catalog.py', '--stage-only', '--source-dir', source, '--stage-dir', work / 'stages']
    path = Path(subprocess.check_output(command, encoding='utf-8').strip())
    manifest = json.loads((path / 'mods/catalog.json').read_bytes())
    assert {row['id'] for row in manifest['mods']} == {row['id'] for row in CONFIG}
    for row in manifest['mods']:
        original = (source / row['fileName']).read_bytes()
        assert len(original) == row['bytes'] and sha(original) == row['sha256']
        assert (path / 'mods' / row['fileName']).read_bytes() == original
    printer = next(row for row in manifest['mods'] if row['id'] == 'litematica-printer')
    with ZipFile(path / 'mods' / printer['fileName']) as outer:
        wrapper = json.loads(outer.read('fabric.mod.json'))
        assert wrapper['id'] == printer['packageId'] == 'litematica-printer-wrapper'
        with ZipFile(io.BytesIO(outer.read(wrapper['jars'][0]['file']))) as inner:
            logical = json.loads(inner.read('fabric.mod.json'))
            assert logical['id'] == printer['id'] and logical['version'] == printer['version'] == wrapper['version']
    return path


def archive_payload(path, payload):
    with tarfile.open(path, 'w:gz') as archive:
        for name, data in payload.items():
            member = tarfile.TarInfo(name)
            member.size = len(data)
            archive.addfile(member, io.BytesIO(data))
    return path


def deployment_cases(work, stage_path):
    server = work / 'update-root'
    previous = server / 'releases/previous'
    (previous / 'universal').mkdir(parents=True)
    (previous / 'mods').mkdir()
    originals = {'existing-hub.jar': b'old Hub package', 'latest.json': b'{"version":"bridge"}\n',
                 'universal/latest.json': b'{"version":"existing"}\n', 'mods/historical.jar': b'old mod package'}
    for name, data in originals.items():
        (previous / name).write_bytes(data)
    sums = ''.join(f'{sha(data)}  {name}\n' for name, data in sorted(originals.items())).encode()
    (previous / 'SHA256SUMS').write_bytes(sums)
    (server / 'current').symlink_to(previous)

    def deploy(path, expected, error=None):
        result = subprocess.run([sys.executable, ROOT / 'deploy-mod-catalog.py', path, expected, '--root', server],
                                capture_output=True, encoding='utf-8')
        if error:
            assert result.returncode != 0 and error in result.stderr, result.stderr
        else:
            assert result.returncode == 0, result.stderr
        return (server / 'current').resolve()

    archive = stage_path / 'mods-catalog.tar.gz'
    assert deploy(archive, '0' * 64, 'Cloud changed') == previous
    (previous / 'existing-hub.jar').write_bytes(b'tampered live snapshot')
    assert deploy(archive, sha(sums), 'does not match SHA256SUMS') == previous
    (previous / 'existing-hub.jar').write_bytes(originals['existing-hub.jar'])
    current = deploy(archive, sha(sums))
    assert current != previous and (current / 'mods/catalog.json').read_bytes() == (stage_path / 'mods/catalog.json').read_bytes()
    for name, data in originals.items():
        assert (previous / name).read_bytes() == (current / name).read_bytes() == data
        assert ((previous / name).stat().st_ino == (current / name).stat().st_ino) == name.endswith('.jar')
    checksums = {path.relative_to(current).as_posix(): sha(path.read_bytes()) for path in current.rglob('*')
                 if path.is_file() and path.name != 'SHA256SUMS'}
    live_sums = (current / 'SHA256SUMS').read_bytes()
    assert live_sums.decode() == ''.join(f'{digest}  {name}\n' for name, digest in sorted(checksums.items()))

    with tarfile.open(archive, 'r:gz') as source:
        payload = {member.name: source.extractfile(member).read() for member in source}
    target = 'mods/modmenu-21.0.1.jar'
    assert deploy(archive_payload(work / 'tampered.tar.gz', {**payload, target: b'modified'}), sha(live_sums),
                  'digest mismatch') == current
    assert deploy(archive_payload(work / 'unsafe.tar.gz', {**payload, 'mods/../outside.jar': b'unsafe'}), sha(live_sums),
                  'Unexpected archive member') == current
    assert not (server / 'outside.jar').exists()
    for new_id, message in (('modmenu', 'Published binaries are immutable'), ('forged-mod', 'Package ID/version mismatch')):
        altered = dict(payload)
        altered[target] = jar(new_id, '21.0.1', extra=b'changed bytes')
        catalog = json.loads(altered['mods/catalog.json'])
        row = next(row for row in catalog['mods'] if row['id'] == 'modmenu')
        row.update(bytes=len(altered[target]), sha256=sha(altered[target]))
        altered['mods/catalog.json'] = json.dumps(catalog).encode()
        altered['release-checksums.json'] = json.dumps({name: sha(data) for name, data in altered.items()
                                                       if name != 'release-checksums.json'}).encode()
        assert deploy(archive_payload(work / (new_id + '.tar.gz'), altered), sha(live_sums), message) == current
    assert set((server / 'releases').iterdir()) == {previous, current}
    print('Passed read-only staging, JiJ metadata, atomic snapshot, immutable binaries, path and digest rejection', flush=True)


def wait_until(condition, message):
    deadline = time.monotonic() + 12
    while not condition():
        assert time.monotonic() < deadline, message
        time.sleep(0.025)


def installer_cases(work):
    classes = work / 'jdk-only'
    subprocess.run([JAVA / 'javac', '--release', '21', '-encoding', 'UTF-8', '-d', classes,
                    SRC / 'HubModInstaller.java', FIXTURES / 'ModInstallerParent.java'], check=True)
    old = jar('fixture-mod', '1.0')
    new = jar('fixture-mod', '2.0')
    for case in ('install', 'replace', 'update', 'remove', 'staged-tamper', 'target-tamper', 'traversal', 'symlink', 'undo'):
        root = work / ('installer-' + case)
        directory, mods = root / 'mod-manager', root / 'mods'
        staged = directory / 'staged'
        staged.mkdir(parents=True)
        mods.mkdir()
        source = staged / (sha(new) + '.jar')
        source.write_bytes(new)
        old_file, target = mods / 'old.jar', mods / 'new.jar'
        if case in ('update', 'remove', 'target-tamper'):
            old_file.write_bytes(old)
        if case == 'replace':
            target.write_bytes(old)
        if case == 'symlink':
            outside = root / 'outside.jar'
            outside.write_bytes(old)
            target.symlink_to(outside)
        action = 'REMOVE' if case == 'remove' else 'UPDATE' if old_file.exists() else 'INSTALL'
        record = dict(action=action, id='fixture-mod', fileName='' if action == 'REMOVE' else '../outside.jar' if case == 'traversal' else 'new.jar',
                      sha256='' if action == 'REMOVE' else sha(new), previousFile='old.jar' if old_file.exists() else '',
                      previousSha256=sha(old) if old_file.exists() else '', targetSha256=sha(old) if case == 'replace' else '', requires=[])
        plan = directory / 'pending-mods.json'
        plan.write_text('{"schema":1,"changes":[\n' + json.dumps(record, separators=(',', ':')) + '\n]}\n')
        parent = subprocess.Popen([JAVA / 'java', '-cp', classes, 'dev.cloudflight.ModInstallerParent', directory, mods],
                                  stdin=subprocess.PIPE)
        try:
            wait_until(lambda: (directory / 'helper-pid').is_file(), 'helper never launched')
            with ZipFile(next(directory.glob('installer-*.jar'))) as helper:
                assert helper.namelist() == ['dev/cloudflight/HubModInstaller.class']
            assert plan.is_file() and not (directory / 'backups').exists(), 'helper acted before client exit'
            assert target.exists() == (case in ('replace', 'symlink'))
            if case == 'staged-tamper':
                source.write_bytes(b'corrupt staged file')
            if case == 'target-tamper':
                old_file.write_bytes(b'replaced after plan')
            if case == 'undo':
                plan.unlink()
        finally:
            parent.communicate(timeout=12)
        assert parent.returncode == 0
        failure = directory / 'install-error.txt'
        if case in ('staged-tamper', 'target-tamper', 'traversal', 'symlink'):
            wait_until(failure.is_file, f'{case} silent failure; log: {directory / "installer.log"}')
            assert failure.read_text().startswith('插件变更未能生效：') and plan.is_file()
            if case == 'symlink':
                assert target.is_symlink() and outside.read_bytes() == old
            else:
                assert not target.exists()
            if case == 'target-tamper':
                assert old_file.read_bytes() == b'replaced after plan'
        elif case == 'undo':
            wait_until(lambda: (directory / 'installer.lock').exists(), 'installer did not reach the plan check')
            assert not target.exists() and not failure.exists()
        else:
            wait_until(lambda: not plan.exists() or failure.exists(), f'{case} timed out; log: {directory / "installer.log"}')
            assert not failure.exists(), failure.read_text
            if case == 'remove':
                assert not target.exists()
            else:
                assert target.read_bytes() == new
            assert not old_file.exists()
            if case in ('replace', 'update', 'remove'):
                backup = list((directory / 'backups').glob('*/*.jar'))
                assert len(backup) == 1 and backup[0].read_bytes() == old
    print('Passed JDK-only child waiting for parent, install/replace/update/remove/undo, backups and tamper rejection', flush=True)


def wire_data(path, stage_path, base):
    manifest = json.loads((stage_path / 'mods/catalog.json').read_bytes())
    for variant in ('good', 'bad-sha', 'bad-metadata', 'wrong-game', 'oversize', 'bad-origin',
                    'foreign-redirect', 'cleartext-redirect', 'safe-redirect'):
        folder = path / variant
        folder.mkdir(parents=True)
        rows = [dict(row) for row in manifest['mods']]
        for row in rows:
            name = row['fileName']
            row['url'] = base + variant + '/' + name
            data = (stage_path / 'mods' / name).read_bytes()
            if row['id'] == 'modmenu':
                if variant == 'bad-sha':
                    data = b'X' + data[1:]
                elif variant in ('bad-metadata', 'wrong-game'):
                    data = jar('forged-mod' if variant == 'bad-metadata' else 'modmenu', '21.0.1',
                               game='26.2' if variant == 'wrong-game' else '26.3')
                    row.update(bytes=len(data), sha256=sha(data))
                elif variant == 'oversize':
                    data += b'exceeds advertised bound'
                elif variant == 'bad-origin':
                    row['url'] = 'https://127.0.0.1:1/' + variant + '/' + name
                elif variant.endswith('redirect'):
                    location = {'foreign-redirect': 'https://127.0.0.1:1/other.jar',
                                'cleartext-redirect': base.replace('https:', 'http:') + 'good/' + name,
                                'safe-redirect': '/good/' + name}[variant]
                    (folder / (name + '.location')).write_text(location)
            (folder / name).write_bytes(data)
        (folder / 'catalog.json').write_text(json.dumps({'schema': 1, 'mods': rows}, ensure_ascii=False), encoding='utf-8')


def client_cases(work, stage_path, targets, require_https):
    data_dir = work / 'wire'

    class Handler(BaseHTTPRequestHandler):
        def log_message(self, *_):
            pass

        def do_GET(self):
            path = data_dir / self.path.lstrip('/')
            if '..' in Path(self.path).parts or not path.is_file():
                self.send_error(404)
                return
            redirect = path.with_name(path.name + '.location')
            data = b'' if redirect.is_file() else path.read_bytes()
            self.send_response(302 if redirect.is_file() else 200)
            if redirect.is_file():
                self.send_header('Location', redirect.read_text())
            self.send_header('Content-Length', str(len(data)))
            self.end_headers()
            self.wfile.write(data)

    try:
        server = ThreadingHTTPServer(('127.0.0.1', 0), Handler)
    except PermissionError:
        if require_https:
            raise
        server = None
    tls_options = []
    if server is None:
        base = 'https://localhost:43133/'
        print('SKIP real loopback HTTPS (sandbox forbids bind); exercising the real transport with an in-process HTTP fixture', flush=True)
    else:
        key, cert, trust = (work / name for name in ('localhost.key', 'localhost.pem', 'trust.p12'))
        subprocess.run(['openssl', 'req', '-x509', '-newkey', 'rsa:2048', '-nodes', '-days', '1', '-subj', '/CN=localhost',
                        '-addext', 'subjectAltName=DNS:localhost', '-keyout', key, '-out', cert], check=True, capture_output=True)
        subprocess.run([JAVA / 'keytool', '-importcert', '-noprompt', '-file', cert, '-keystore', trust, '-storepass', 'fixture-only'],
                       check=True, capture_output=True)
        context = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
        context.load_cert_chain(cert, key)
        server.socket = context.wrap_socket(server.socket, server_side=True)
        base = f'https://localhost:{server.server_port}/'
        tls_options = [f'-Djavax.net.ssl.trustStore={trust}', '-Djavax.net.ssl.trustStorePassword=fixture-only']
    wire_data(data_dir, stage_path, base)
    if server is not None:
        threading.Thread(target=server.serve_forever, daemon=True).start()
    try:
        for game in targets:
            client_case(work, data_dir, base, game, tls_options)
    finally:
        if server is not None:
            server.shutdown()
            server.server_close()


def client_case(work, data_dir, base, game, tls_options):
    compiled = compiled_target(game)
    jars = (compiled / 'classpath.txt').read_text().strip().split(os.pathsep)
    classpath = os.pathsep.join(map(str, [compiled / 'classes', *jars]))
    runtime = os.pathsep.join(path for path in classpath.split(os.pathsep)
                              if not any(name in Path(path).name.lower() for name in ('litematica', 'malilib', 'tweakeroo')))
    output = work / game
    output.mkdir()
    fixture_dir = ROOT / 'src/test/build-ui'
    sources = sorted(fixture_dir.rglob('*.java'))
    names = ['HubModInstaller.java', 'HubModManager.java', 'HubUpdateTransport.java', 'BoundedBodyHandler.java',
             'ui/mods/ModsView.java', 'compat/PrinterCapabilities.java',
             'ui/building/BuildView.java', 'ui/building/BuildTypeModal.java', 'ui/settings/BuildSettings.java',
             'ui/building/BuildCreateModal.java', 'ui/building/BuildInfoModal.java', 'ui/building/BuildMaterialsModal.java',
             'ui/building/BuildDeliveryModal.java', 'ui/shell/HubSessionState.java', 'building/BuildWorkflow.java',
             'building/BuildProjectData.java', 'building/BuildProjectionLease.java', 'building/BuildCheckCache.java', 'compat/AutomationCameraGuard.java']
    subprocess.run([JAVA / 'javac', '--release', '25', '-proc:none', '-encoding', 'UTF-8', '-cp', classpath, '-d', output,
                    *sources, *(SRC / name for name in names), FIXTURES / 'ModManagerTest.java'], check=True)
    shutil.rmtree(output / 'fi')
    subprocess.run([JAVA / 'java', '-Djava.awt.headless=true', *tls_options, '-cp', str(output) + os.pathsep + runtime,
                    'dev.cloudflight.ModManagerTest', output, base, 'https' if tls_options else 'fixture', data_dir], check=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--minecraft', choices=(*TARGETS, 'all'), default='all')
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument('--client-only', action='store_true')
    mode.add_argument('--shared-only', action='store_true')
    parser.add_argument('--require-https', action='store_true', help='fail instead of using the in-process transport fixture if loopback bind is denied')
    args = parser.parse_args()
    with tempfile.TemporaryDirectory(prefix='tsl-mod-manager-') as temp:
        work = Path(temp).resolve()
        mock_stage = stage(work, synthetic_source(work))
        real = mock_stage
        if not args.client_only:
            if PRISM.is_dir():
                real = stage(work, PRISM)
                print('Read-only real PrismLauncher catalog verified (5 JARs, EMT wrapper and nested metadata)', flush=True)
            else:
                print('PrismLauncher mods directory not available; validated synthetic JARs', flush=True)
            deployment_cases(work, real)
            installer_cases(work)
        if not args.shared_only:
            client_cases(work, real, TARGETS if args.minecraft == 'all' else (args.minecraft,), args.require_https)


if __name__ == '__main__':
    main()
