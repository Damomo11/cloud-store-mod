#!/usr/bin/env python3
"""Exercise the real deploy CLI against isolated snapshots and a validated release archive."""
from pathlib import Path
import argparse, hashlib, json, subprocess, sys, tarfile, tempfile

root=Path(__file__).resolve().parent
parser=argparse.ArgumentParser(description=__doc__)
parser.add_argument('archive',type=Path)
args=parser.parse_args()
archive=args.archive.resolve(strict=True)
with tarfile.open(archive,'r:gz') as handle:
 payload={member.name:handle.extractfile(member).read() for member in handle.getmembers()}
manifest=json.loads(payload['universal/latest.json'])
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
  (previous/'universal/latest.json').write_text('{"version":"previous"}')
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
  assert json.loads((current/'universal/latest.json').read_text())['version']==manifest['version']
  assert hashlib.sha256((current/package).read_bytes()).hexdigest()==manifest['sha256']
  assert (current/'mods/catalog.json').read_bytes()==before[Path('mods/catalog.json')]
  assert all((current/name).read_bytes()==data for name,data in payload.items()),'Published payload changed'

print('Passed immutable JAR sharing, independent rollback metadata, payload integrity and overwrite rejection')
