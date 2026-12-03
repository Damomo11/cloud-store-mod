#!/usr/bin/env python3
"""Server-side atomic deployment of an already verified two-target release."""
import hashlib
import json
import os
from pathlib import Path, PurePosixPath
import shutil
import sys
import tarfile
from datetime import datetime, timezone
import zipfile

root = Path('/opt/tsl-hub-updates')
previous = (root / 'current').resolve(strict=True)
expected = sys.argv[2]
if hashlib.sha256((previous / 'latest.json').read_bytes()).hexdigest() != expected:
    raise RuntimeError('Cloud changed since preparation; left unchanged')
with tarfile.open(sys.argv[1], 'r:gz') as archive:
    members = archive.getmembers()
    if len(members) > 12 or any(not m.isfile() or m.size > 64 * 1024 * 1024 for m in members):
        raise RuntimeError('Unexpected release archive')
    payload = {m.name: archive.extractfile(m).read() for m in members}
if len(payload) != len(members):
    raise RuntimeError('Duplicate release paths')
for name in payload:
    p = PurePosixPath(name)
    if p.is_absolute() or '..' in p.parts:
        raise RuntimeError('Unsafe release path')
checksums = json.loads(payload['release-checksums.json'])
if set(checksums) != set(payload) - {'release-checksums.json'}:
    raise RuntimeError('Incomplete checksums')
for name, digest in checksums.items():
    if hashlib.sha256(payload[name]).hexdigest() != digest:
        raise RuntimeError('Release checksum mismatch: ' + name)
manifest = json.loads(payload['latest.json'])
version = manifest['version']
if not version or any(c not in '0123456789.-abcdefghijklmnopqrstuvwxyz' for c in version):
    raise RuntimeError('Invalid version')
allowed = {'latest.json', 'history.json', 'release-checksums.json'}
for game in ('26.1.2','26.3'):
    allowed |= {game + '/latest.json', f'muyu-hub-{version}+mc{game}.jar'}
if set(payload) != allowed or payload['latest.json'] != payload['26.3/latest.json']:
    raise RuntimeError('A release must include both game versions and the legacy 26.3 manifest')
for game in ('26.1.2','26.3'):
    m = json.loads(payload[game + '/latest.json'])
    name = f'muyu-hub-{version}+mc{game}.jar'
    if (m['version'] != version or m['minecraft'] != game or m['modId'] != 'flight_console'
            or m['bytes'] != len(payload[name]) or m['sha256'] != checksums[name]
            or m['url'] != 'https://101.42.109.219/tsl-hub/' + name):
        raise RuntimeError('Mismatched release manifest')
    import io
    with zipfile.ZipFile(io.BytesIO(payload[name])) as jar:
        meta = json.loads(jar.read('fabric.mod.json'))
        if meta['id'] != 'flight_console' or meta['version'] != version or meta['depends']['minecraft'] != game:
            raise RuntimeError('Mismatched JAR metadata')
        if json.loads(jar.read('assets/flight_console/update-history.json')) != json.loads(payload['history.json']):
            raise RuntimeError('History differs from the JAR')
release = root / 'releases' / (version + '-dual-' + datetime.now(timezone.utc).strftime('%Y%m%dT%H%M%SZ'))
# Previous release is retained for rollback; historical binary packages are immutable.
if any(p.is_symlink() for p in previous.rglob('*')):
    raise RuntimeError('Unexpected symlink in previous release')
shutil.copytree(previous, release)
for name, data in payload.items():
    path = release / name
    if name.endswith('.jar') and path.exists() and path.read_bytes() != data:
        raise RuntimeError('Refusing to overwrite a published version: ' + name)
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_bytes(data)
    path.chmod(0o644)
for path in previous.rglob('*.jar'):
    if (release / path.relative_to(previous)).read_bytes() != path.read_bytes():
        raise RuntimeError('Historical package changed')
files = sorted(p for p in release.rglob('*') if p.is_file() and p.name != 'SHA256SUMS')
(release / 'SHA256SUMS').write_text(''.join(
    hashlib.sha256(p.read_bytes()).hexdigest() + '  ' + p.relative_to(release).as_posix() + '\n' for p in files))
link = root / ('.current-' + release.name)
link.symlink_to(release)
os.replace(link, root / 'current')
print(json.dumps({'previous': str(previous), 'current': str(release), 'version': version, 'minecraft': ['26.1.2','26.3']}))
