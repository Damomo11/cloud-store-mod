#!/usr/bin/env python3
"""Validate and atomically publish one universal release plus one-time legacy bridges."""
import fcntl,hashlib,io,json,os,shutil,sys,tarfile,zipfile
from datetime import datetime,timezone
from pathlib import Path,PurePosixPath
root=Path('/opt/tsl-hub-updates')
publication_lock=(root/'.publish.lock').open('a');fcntl.flock(publication_lock,fcntl.LOCK_EX)
previous=(root/'current').resolve(strict=True)
if hashlib.sha256((previous/'SHA256SUMS').read_bytes()).hexdigest()!=sys.argv[2]:raise RuntimeError('Cloud changed during preparation; left unchanged')
with tarfile.open(sys.argv[1],'r:gz') as archive:
 members=archive.getmembers()
 if len(members)>12 or any(not m.isfile() or m.size>64*1024*1024 for m in members):raise RuntimeError('Unexpected release archive')
 payload={m.name:archive.extractfile(m).read() for m in members}
if len(payload)!=len(members):raise RuntimeError('Duplicate release paths')
for name in payload:
 p=PurePosixPath(name)
 if p.is_absolute() or '..' in p.parts:raise RuntimeError('Unsafe release path')
checksums=json.loads(payload['release-checksums.json'])
if set(checksums)!=set(payload)-{'release-checksums.json'}:raise RuntimeError('Incomplete checksums')
for name,digest in checksums.items():
 if hashlib.sha256(payload[name]).hexdigest()!=digest:raise RuntimeError('Release digest mismatch')
m=json.loads(payload['universal/latest.json']);version=m['version']
if not version or any(c not in '0123456789.' for c in version):raise RuntimeError('Invalid release version')
games=m['minecraft']
if not isinstance(games,list) or len(games)!=17 or len(set(games))!=17:raise RuntimeError('Incomplete support matrix')
allowed={'latest.json','history.json','universal/latest.json','release-checksums.json',f'TSLHub-{version}-MC1.21.x-26.3-Universal.jar'}
for game in ('26.1.2','26.3'):allowed|={game+'/latest.json',f'muyu-hub-0.10.0-compat+mc{game}.jar'}
if set(payload)!=allowed or payload['latest.json']!=payload['26.3/latest.json']:raise RuntimeError('Missing universal or migration channel')
for channel in ('universal','26.1.2','26.3'):
 manifest=json.loads(payload[channel+'/latest.json']);name=f'TSLHub-{version}-MC1.21.x-26.3-Universal.jar' if channel=='universal' else f'muyu-hub-0.10.0-compat+mc{channel}.jar'
 if manifest['modId']!='flight_console' or manifest['bytes']!=len(payload[name]) or manifest['sha256']!=checksums[name] or manifest['url']!='https://101.42.109.219/tsl-hub/'+name:raise RuntimeError('Manifest mismatch')
 with zipfile.ZipFile(io.BytesIO(payload[name])) as jar:
  meta=json.loads(jar.read('fabric.mod.json'))
  if meta['id']!='flight_console' or meta['version']!=manifest['version'] or meta['depends']['minecraft']!=manifest['minecraft']:raise RuntimeError('Metadata mismatch')
  if channel=='universal' and json.loads(jar.read('assets/flight_console/update-history.json'))!=json.loads(payload['history.json']):raise RuntimeError('History mismatch')
  if channel=='universal':
   index=json.loads(jar.read('assets/flight_console/runtime-index.json'))
   if set(index)!=set(games):raise RuntimeError('Missing version module')
   for game in games:
    data=jar.read(index[game]['file'])
    if hashlib.sha256(data).hexdigest()!=index[game]['sha256']:raise RuntimeError('Module checksum mismatch')
    with zipfile.ZipFile(io.BytesIO(data)) as runtime:
     inner=json.loads(runtime.read('fabric.mod.json'))
     if inner['id']!='flight_console_runtime' or inner['depends']['minecraft']!=game:raise RuntimeError('Wrong module target')
release=root/'releases'/(version+'-universal-'+datetime.now(timezone.utc).strftime('%Y%m%dT%H%M%SZ'))
if any(p.is_symlink() for p in previous.rglob('*')):raise RuntimeError('Unexpected previous release symlink')
def copy_release_file(source,destination):
 if Path(source).suffix=='.jar':os.link(source,destination)
 else:shutil.copy2(source,destination)
# Published JARs are immutable; share their storage across snapshots while
# keeping manifests and checksums independent for rollback.
shutil.copytree(previous,release,copy_function=copy_release_file)
for name,data in payload.items():
 path=release/name
 if name.endswith('.jar') and path.exists():
  if path.read_bytes()!=data:raise RuntimeError('Published binaries are immutable')
  continue
 path.parent.mkdir(parents=True,exist_ok=True);path.write_bytes(data);path.chmod(0o644)
for path in previous.rglob('*.jar'):
 if (release/path.relative_to(previous)).read_bytes()!=path.read_bytes():raise RuntimeError('Historical binary changed')
files=sorted(p for p in release.rglob('*') if p.is_file() and p.name!='SHA256SUMS')
(release/'SHA256SUMS').write_text(''.join(hashlib.sha256(p.read_bytes()).hexdigest()+'  '+p.relative_to(release).as_posix()+'\n' for p in files))
link=root/('.current-'+release.name);link.symlink_to(release);os.replace(link,root/'current')
print(json.dumps({'previous':str(previous),'current':str(release),'version':version,'minecraft':games}))
