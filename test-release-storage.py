#!/usr/bin/env python3
"""Exercise the real deploy CLI against isolated snapshots and a validated release archive."""
from pathlib import Path
import argparse, hashlib, io, json, subprocess, sys, tarfile, tempfile, zipfile

root=Path(__file__).resolve().parent
parser=argparse.ArgumentParser(description=__doc__)
parser.add_argument('archive',type=Path)
args=parser.parse_args()
archive=args.archive.resolve(strict=True)
with tarfile.open(archive,'r:gz') as handle:
 payload={member.name:handle.extractfile(member).read() for member in handle.getmembers()}
beta_only='universal/latest.json' not in payload
manifest=json.loads(payload['beta/latest.json' if beta_only else 'universal/latest.json'])
package=Path(manifest['url']).name
source=(root/'deploy-universal-update.py').read_text()
needle="root=Path('/opt/tsl-hub-updates')"
assert source.count(needle)==1

with tempfile.TemporaryDirectory(prefix='tsl-release-storage-') as folder:
 folder=Path(folder)
 script=folder/'deploy.py'
 script.write_text(source.replace(needle,'root=Path(sys.argv[3])'))
 for conflict in (False,True):
  site=folder/str(conflict);previous=site/'releases/previous';previous.mkdir(parents=True);previous=previous.resolve()
  (site/'current').symlink_to(previous)
  (previous/'universal').mkdir()
  (previous/'universal/latest.json').write_text('{"version":"0.0.1"}')
  (previous/'history.json').write_text('["previous"]')
  (previous/'SHA256SUMS').write_text('previous checksums\n')
  (previous/'old-version.jar').write_bytes(b'immutable historical plugin')
  (previous/'mods').mkdir()
  (previous/'mods/catalog.json').write_text('{"schema":1,"mods":[]}')
  (previous/'mods/historical.jar').write_bytes(b'immutable catalog mod')
  for name,data in payload.items():
   if name.endswith('.jar') and name!=package:(previous/name).write_bytes(data)
  if conflict:(previous/package).write_bytes(b'previously published different bytes')
  before={path.relative_to(previous):path.read_bytes() for path in previous.rglob('*') if path.is_file()}
  digest=hashlib.sha256((previous/'SHA256SUMS').read_bytes()).hexdigest()
  result=subprocess.run([sys.executable,str(script),str(archive),digest,str(site)],capture_output=True,text=True)
  assert all((previous/name).read_bytes()==data for name,data in before.items()),'Previous release changed'
  current=(site/'current').resolve()
  if conflict:
   assert result.returncode!=0 and 'Published binaries are immutable' in result.stderr
   assert current==previous,'Failed release switched the live pointer'
   continue
  assert result.returncode==0,result.stderr
  assert current!=previous
  for name in before:
   if name.suffix=='.jar':assert (current/name).stat().st_ino==(previous/name).stat().st_ino,'Historical JAR was copied'
   else:assert (current/name).stat().st_ino!=(previous/name).stat().st_ino,'Mutable metadata shares storage'
  if beta_only:
   for channel in ('universal/latest.json','history.json'):
    assert (current/channel).read_bytes()==(previous/channel).read_bytes(),'Beta changed the stable channel'
  else:
   assert json.loads((current/'universal/latest.json').read_text())['version']==manifest['version']
  assert hashlib.sha256((current/package).read_bytes()).hexdigest()==manifest['sha256']
  assert (current/'mods/catalog.json').read_bytes()==before[Path('mods/catalog.json')]
  assert all((current/name).read_bytes()==data for name,data in payload.items()),'Published payload changed'
  assert json.loads((current/'beta/latest.json').read_bytes())['version']==manifest['version']

 if beta_only:
  print('Passed actual beta payload, stable channel isolation, immutable JAR sharing and overwrite rejection')
  sys.exit(0)

 # Build an isolated pre-release envelope around the tested modules, never contact the public host.
 site=folder/'channels'
 initial=site/'releases/initial'
 (initial/'universal').mkdir(parents=True)
 (initial/'universal/latest.json').write_text('{"version":"0.0.1"}')
 (initial/'history.json').write_text('[]')
 (initial/'SHA256SUMS').write_text('initial checksums')
 (site/'current').symlink_to(initial)
 beta=manifest['version']+'-beta.1'
 beta_name=package.replace(manifest['version'],beta)
 rows=[dict(version=beta,notes='fixture',date='2026-12-12')]+json.loads(payload['beta/history.json'])[1:]
 binary=io.BytesIO()
 with zipfile.ZipFile(io.BytesIO(payload[package])) as original,zipfile.ZipFile(binary,'w') as out:
  index_name='assets/flight_console/runtime-index.json'
  index=json.loads(original.read(index_name))
  for entry in original.infolist():
   if entry.filename==index_name:continue
   data=original.read(entry)
   if entry.filename=='fabric.mod.json':data=json.dumps(dict(json.loads(data),version=beta)).encode()
   if entry.filename=='assets/flight_console/update-history.json':data=json.dumps(rows).encode()
   if entry.filename.endswith('.jar'):
    buffer=io.BytesIO()
    with zipfile.ZipFile(io.BytesIO(data)) as source_module,zipfile.ZipFile(buffer,'w') as module:
     for member in source_module.infolist():
      content=source_module.read(member)
      if member.filename in ('fabric.mod.json','assets/flight_console/build-target.json'):
       content=content.replace(manifest['version'].encode(),beta.encode())
      module.writestr(member,content)
    data=buffer.getvalue()
    for row in index.values():
     for key,digest in (('file','sha256'),('common','commonSha256')):
      if row[key]==entry.filename:row[digest]=hashlib.sha256(data).hexdigest()
   out.writestr(entry,data)
  out.writestr(index_name,json.dumps(index).encode())
 meta=dict(json.loads(payload['beta/latest.json']),version=beta,history=rows[:64],notes='fixture',
           url=manifest['url'].replace(package,beta_name),sha256=hashlib.sha256(binary.getvalue()).hexdigest(),bytes=len(binary.getvalue()))
 files={beta_name:binary.getvalue(),'beta/latest.json':json.dumps(meta).encode(),'beta/history.json':json.dumps(rows).encode()}
 def beta_archive(contents):
  checks={k:hashlib.sha256(v).hexdigest() for k,v in contents.items()}
  path=folder/'fixture.tar.gz'
  with tarfile.open(path,'w:gz',compresslevel=1) as handle:
   for name,data in {**contents,'beta/release-checksums.json':json.dumps(checks).encode()}.items():
    info=tarfile.TarInfo(name);info.size=len(data);handle.addfile(info,io.BytesIO(data))
  return path
 def deploy(path,success):
  prior=(site/'current').resolve()
  digest=hashlib.sha256((prior/'SHA256SUMS').read_bytes()).hexdigest()
  result=subprocess.run([sys.executable,str(script),str(path),digest,str(site)],capture_output=True,text=True)
  assert (result.returncode==0)==success,result.stderr
  live=(site/'current').resolve()
  assert (live!=prior)==success
  return live
 deploy(beta_archive({**files,'universal/latest.json':files['beta/latest.json']}),False)
 candidate=beta_archive(files)
 live=deploy(candidate,True)
 assert (live/'universal/latest.json').read_bytes()==(initial/'universal/latest.json').read_bytes()
 assert (live/'history.json').read_bytes()==(initial/'history.json').read_bytes()
 assert json.loads((live/'beta/latest.json').read_bytes())['version']==beta
 live=deploy(archive,True)
 assert all(json.loads((live/channel/'latest.json').read_bytes())['version']==manifest['version'] for channel in ('beta','universal'))
 deploy(candidate,False)
 print('Passed opt-in only publishing, stable promotion, channel isolation and rollback rejection')

print('Passed immutable JAR sharing, independent rollback metadata, payload integrity and overwrite rejection')
