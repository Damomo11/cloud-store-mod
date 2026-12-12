#!/usr/bin/env python3
"""Publish one universal package; keep the two original channels as one-time migration bridges."""
import argparse,hashlib,json,re,shutil,subprocess,tarfile,time
from datetime import datetime,timezone
from concurrent.futures import ThreadPoolExecutor
from build_universal_support import ROOT,WORK,TARGETS,_module,checked_fabric_results
parser=argparse.ArgumentParser(description=__doc__)
parser.add_argument('--publish',action='store_true')
parser.add_argument('--reuse-validation',action='store_true')
parser.add_argument('--beta',action='store_true',help='Publish X.Y.Z-beta.N to the opt-in channel only')
parser.add_argument('--migrate-github',action='store_true',help='Update the old GitHub manifest once, after the self-hosted channel is verified')
args=parser.parse_args()
if args.beta and args.migrate_github:parser.error('Beta releases cannot update legacy clients')
if not args.reuse_validation:
 subprocess.run(['python3','build-universal.py'],cwd=ROOT,check=True)
 # Existing isolated behavioral fixtures consume the exact native module output.
 for game in ('26.1.2','26.3'):
  destination=ROOT/('build' if game=='26.3' else 'build/26.1.2');source=WORK/'native'/game
  shutil.rmtree(destination/'classes',ignore_errors=True);shutil.copytree(source/'classes',destination/'classes');shutil.copy2(source/'classpath.txt',destination/'classpath.txt')
 subprocess.run(['python3','validate-universal.py'],cwd=ROOT,check=True)
receipt=json.loads((WORK/'build-receipt.json').read_text());validation=json.loads((WORK/'validation-receipt.json').read_text());version=receipt['version'];jar=__import__('pathlib').Path(receipt['jar'])
if _module.fingerprint()!=receipt['sourceSha256'] or validation['sourceSha256']!=receipt['sourceSha256'] or validation['jarSha256']!=receipt['sha256'] or hashlib.sha256(jar.read_bytes()).hexdigest()!=receipt['sha256']:raise RuntimeError('Artifact/source/validation mismatch')
if {c['name'] for c in validation['checks']}!={'behavior','update-matrix','all-clients','optional-printers','local-schematics','update-http'}:raise RuntimeError('Incomplete validation')
for check in validation['checks']:
 if hashlib.sha256(__import__('pathlib').Path(check['log']).read_bytes()).hexdigest()!=check['sha256']:raise RuntimeError('Validation log changed')
for requested in (False,True):checked_fabric_results(requested,receipt['sha256'])
if not re.fullmatch(r'\d+\.\d+\.\d+'+(r'-beta\.[1-9]\d*' if args.beta else ''),version,re.ASCII):
 parser.error('Use X.Y.Z for a stable release or X.Y.Z-beta.N with --beta')
primary='beta' if args.beta else 'universal'
channels=('beta',) if args.beta else ('universal','beta','26.1.2','26.3')
stage=ROOT/'build/releases'/(version+'-'+primary+'-'+datetime.now(timezone.utc).strftime('%Y%m%dT%H%M%SZ'));site=stage/'site';site.mkdir(parents=True)
history=ROOT/'src/main/resources/assets/flight_console/update-history.json';notes=json.loads(history.read_text())
if notes[0]['version']!=version:raise RuntimeError('Missing release notes')
(stage/'notes.txt').write_text(notes[0]['notes']+'\n')
for channel in channels:
 history_url=[]
 if channel in ('universal','beta'):
  binary=jar
  rows=notes if channel=='beta' else [row for row in notes if '-beta.' not in row['version']]
  archive_path='beta/history.json' if channel=='beta' else 'history.json'
  (site/archive_path).parent.mkdir(exist_ok=True)
  (site/archive_path).write_text(json.dumps(rows,ensure_ascii=False,indent=2)+'\n')
  channel_history=stage/(channel+'-history.json')
  channel_history.write_text(json.dumps(rows[:64],ensure_ascii=False)+'\n')
  channel_notes=stage/'notes.txt'
  history_url=['--history-url','https://101.42.109.219/tsl-hub/'+archive_path]
 else:
  binary=ROOT/f'dist/muyu-hub-0.10.0-compat+mc{channel}.jar'
  import zipfile
  with zipfile.ZipFile(binary) as z:bridge_history=json.loads(z.read('assets/flight_console/update-history.json'))
  channel_history=stage/('bridge-history-'+channel+'.json');channel_history.write_text(json.dumps(bridge_history,ensure_ascii=False))
  channel_notes=stage/('bridge-notes-'+channel+'.txt');channel_notes.write_text(next(row['notes'] for row in bridge_history if row['version']=='0.10.0-compat'))
 if not (site/binary.name).exists():shutil.copy2(binary,site/binary.name)
 subprocess.run(['python3','release-update.py','--jar',str(binary),'--url','https://101.42.109.219/tsl-hub/'+binary.name,'--notes',str(channel_notes),'--history',str(channel_history),*history_url,'--output',str(site/channel/'latest.json')],cwd=ROOT,check=True)
if not args.beta:shutil.copy2(site/'26.3/latest.json',site/'latest.json')
checksums={p.relative_to(site).as_posix():hashlib.sha256(p.read_bytes()).hexdigest() for p in sorted(site.rglob('*')) if p.is_file()}
(site/('beta/release-checksums.json' if args.beta else 'release-checksums.json')).write_text(json.dumps(checksums,indent=2)+'\n')
archive=stage/'release.tar.gz'
with tarfile.open(archive,'w:gz') as z:
 for p in sorted(site.rglob('*')):
  if p.is_file():z.add(p,arcname=p.relative_to(site))
print('Staged universal release: '+str(stage),flush=True)
if not args.publish:raise SystemExit(0)
if subprocess.run(['git','status','--porcelain'],cwd=ROOT,capture_output=True,text=True,check=True).stdout.strip():raise RuntimeError('Commit all current source changes before publishing')
branch=subprocess.run(['git','branch','--show-current'],cwd=ROOT,capture_output=True,text=True,check=True).stdout.strip()
if branch!='tslhub-universal':raise RuntimeError('Publish from the tslhub-universal branch')
commit=subprocess.run(['git','rev-parse','HEAD'],cwd=ROOT,capture_output=True,text=True,check=True).stdout.strip()
remote_head=subprocess.run(['git','ls-remote','origin','refs/heads/'+branch],cwd=ROOT,capture_output=True,text=True,check=True).stdout.split()
if not remote_head or remote_head[0]!=commit:raise RuntimeError('Push the validated commit before releasing')
ssh=['ssh','-T','-o','BatchMode=yes','-o','ConnectTimeout=10','qiye-server']
expected=subprocess.run([*ssh,'sha256sum /opt/tsl-hub-updates/current/SHA256SUMS'],capture_output=True,text=True,check=True).stdout.split()[0]
remote=subprocess.run([*ssh,'mktemp -d /tmp/tsl-hub-universal.XXXXXX'],capture_output=True,text=True,check=True).stdout.strip()
if not remote.startswith('/tmp/tsl-hub-universal.') or not remote.removeprefix('/tmp/tsl-hub-universal.').isalnum():raise RuntimeError('Unexpected staging path')
subprocess.run(['scp','-o','BatchMode=yes','-o','ConnectTimeout=10',str(archive),str(ROOT/'deploy-universal-update.py'),'qiye-server:'+remote+'/'],check=True)
r=subprocess.run([*ssh,f'sudo -n python3 {remote}/deploy-universal-update.py {remote}/release.tar.gz {expected}'],capture_output=True,text=True,check=True)
(stage/'deployment.json').write_text(r.stdout);print(r.stdout,flush=True)
def verify(channel):
 directory=stage/'public'/channel;directory.mkdir(parents=True)
 def get(url,file):
  p=directory/file;subprocess.run(['curl','-fsS','--proto','=https','--connect-timeout','10','--max-time','120','-H','Cache-Control: no-cache','-o',str(p),url],check=True);return p.read_bytes()
 path=channel+'/latest.json'
 raw=get('https://101.42.109.219/tsl-hub/'+path,'latest.json')
 if hashlib.sha256(raw).hexdigest()!=checksums[path]:raise RuntimeError('Public manifest checksum mismatch')
 manifest=json.loads(raw)
 expected_game=TARGETS if channel in ('universal','beta') else channel
 expected_version=version if channel in ('universal','beta') else '0.10.0-compat'
 if manifest['version']!=expected_version or manifest['minecraft']!=expected_game:raise RuntimeError('Public manifest mismatch')
 if channel!='beta' or args.beta:
  binary=get(manifest['url'],'package.jar')
  if len(binary)!=manifest['bytes'] or hashlib.sha256(binary).hexdigest()!=manifest['sha256']:raise RuntimeError('Public binary checksum mismatch')
 return {'channel':channel,'version':manifest['version'],'url':manifest['url'],'sha256':manifest['sha256'],'bytes':manifest['bytes']}
with ThreadPoolExecutor(max_workers=2) as pool:results=list(pool.map(verify,channels))
(stage/'public-verification.json').write_text(json.dumps(results,indent=2)+'\n');print(json.dumps({'publishedAndVerified':results}),flush=True)
# Verify both files using the exact transport used by Minecraft, including ordinary TLS trust.
subprocess.run(['python3','test-published-update.py','https://101.42.109.219/tsl-hub/'+primary+'/latest.json','64000',checksums[primary+'/latest.json']],cwd=ROOT,check=True)
subprocess.run(['python3','test-published-update.py','https://101.42.109.219/tsl-hub/'+jar.name,str(receipt['bytes']),receipt['sha256']],cwd=ROOT,check=True)
if args.migrate_github:
 # Existing clients check the old fixed URL. It points at this verified self-hosted binary once.
 backup=stage/'github-before';backup.mkdir()
 subprocess.run(['gh','release','download','tslhub-updates','--repo','Damomo11/cloud-store-mod','--pattern','latest.json','--dir',str(backup)],cwd=ROOT,check=True)
 subprocess.run(['gh','release','upload','tslhub-updates','--repo','Damomo11/cloud-store-mod',str(site/'universal/latest.json'),'--clobber'],cwd=ROOT,check=True)
 command=['python3','test-published-update.py','https://github.com/Damomo11/cloud-store-mod/releases/download/tslhub-updates/latest.json','64000',checksums['universal/latest.json']]
 for attempt in range(3):
  result=subprocess.run(command,cwd=ROOT)
  if result.returncode==0:break
  if attempt==2:raise RuntimeError('Old GitHub migration manifest has not matched the self-hosted release; verify before retrying migration')
  print('Waiting for GitHub migration manifest propagation…',flush=True);time.sleep(5)
 (stage/'github-migration.json').write_text(json.dumps({'source':'https://github.com/Damomo11/cloud-store-mod/releases/download/tslhub-updates/latest.json','target':'https://101.42.109.219/tsl-hub/universal/latest.json','version':version,'sha256':checksums['universal/latest.json']},indent=2)+'\n')
