#!/usr/bin/env python3
"""Publish the validated universal package and update manifest through GitHub Releases."""
import argparse,hashlib,json,shutil,subprocess
from datetime import datetime,timezone
from build_universal_support import ROOT,WORK,TARGETS,_module
parser=argparse.ArgumentParser(description=__doc__);parser.add_argument('--publish',action='store_true');parser.add_argument('--reuse-validation',action='store_true');parser.add_argument('--migrate-server',action='store_true');args=parser.parse_args()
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
for file,targets in [('test-receipt.json',TARGETS),('test-printer-receipt.json',['26.1','26.1.1','26.1.2','26.2','26.3'])]:
 report=json.loads((WORK/file).read_text())
 if report['sha256']!=receipt['sha256'] or [r['minecraft'] for r in report['results']]!=targets or not all(r['passed'] for r in report['results']):raise RuntimeError('Incomplete Fabric checks')

repo='Damomo11/cloud-store-mod';channel_tag='tslhub-updates';tag='tslhub-v'+version
stage=ROOT/'build/releases'/(version+'-github-'+datetime.now(timezone.utc).strftime('%Y%m%dT%H%M%SZ'));stage.mkdir(parents=True)
history=ROOT/'src/main/resources/assets/flight_console/update-history.json';records=json.loads(history.read_text())
if records[0]['version']!=version:raise RuntimeError('Missing release notes')
(stage/'notes.txt').write_text(records[0]['notes']+'\n');shutil.copy2(jar,stage/jar.name)
url='https://github.com/'+repo+'/releases/download/'+tag+'/'+jar.name
subprocess.run(['python3','release-update.py','--jar',str(jar),'--url',url,'--notes',str(stage/'notes.txt'),'--history',str(history),'--output',str(stage/'latest.json')],cwd=ROOT,check=True)
(stage/'SHA256SUMS').write_text(receipt['sha256']+'  '+jar.name+'\n')
print('Staged GitHub release: '+str(stage),flush=True)
if not args.publish:raise SystemExit(0)
if subprocess.run(['git','status','--porcelain'],cwd=ROOT,capture_output=True,text=True,check=True).stdout.strip():raise RuntimeError('Commit all current source changes before publishing')
branch=subprocess.run(['git','branch','--show-current'],cwd=ROOT,capture_output=True,text=True,check=True).stdout.strip()
if branch!='tslhub-universal':raise RuntimeError('Publish from the tslhub-universal branch')
commit=subprocess.run(['git','rev-parse','HEAD'],cwd=ROOT,capture_output=True,text=True,check=True).stdout.strip()
remote=subprocess.run(['git','ls-remote','origin','refs/heads/'+branch],cwd=ROOT,capture_output=True,text=True,check=True).stdout.split()
if not remote or remote[0]!=commit:raise RuntimeError('Push the validated commit before releasing')
def gh(*arguments):return subprocess.run(['gh',*arguments,'--repo',repo],cwd=ROOT,check=True,capture_output=True,text=True)
# Versioned binaries are immutable. A draft is published only after all assets exist.
existing=subprocess.run(['gh','release','view',tag,'--repo',repo,'--json','isDraft'],capture_output=True,text=True)
if existing.returncode==0:raise RuntimeError('Release tag already exists; bump the version')
gh('release','create',tag,'--target',commit,'--title','TSL Hub '+version+' · Minecraft 1.21.x–26.3','--notes-file',str(stage/'notes.txt'),'--draft','--latest=false')
gh('release','upload',tag,str(stage/jar.name),str(stage/'SHA256SUMS'),str(stage/'latest.json'))
gh('release','edit',tag,'--draft=false','--latest=false')
# Keep this channel separate from the repository's original Cloud Store releases.
channel=subprocess.run(['gh','release','view',channel_tag,'--repo',repo,'--json','tagName'],capture_output=True,text=True)
if channel.returncode!=0:
 gh('release','create',channel_tag,'--target',commit,'--title','TSL Hub 自动更新频道','--notes','此频道只提供 TSL Hub 更新清单；安装包保留在各版本发布中。','--draft','--latest=false')
 gh('release','upload',channel_tag,str(stage/'latest.json'))
 gh('release','edit',channel_tag,'--draft=false','--latest=false')
else:gh('release','upload',channel_tag,str(stage/'latest.json'),'--clobber')
# Public verification uses ordinary TLS and GitHub's required HTTPS redirects.
def get(url,path):
 subprocess.run(['curl','-fLsS','--proto','=https','--proto-redir','=https','--connect-timeout','10','--max-time','180','--retry','2','-H','Cache-Control: no-cache','-o',str(path),url],check=True)
 return path.read_bytes()
manifest=json.loads(get('https://github.com/'+repo+'/releases/download/'+channel_tag+'/latest.json',stage/'public-latest.json'))
if manifest['version']!=version or manifest['sha256']!=receipt['sha256'] or manifest['minecraft']!=TARGETS:raise RuntimeError('Published update manifest mismatch')
binary=get(manifest['url'],stage/'public-package.jar')
if len(binary)!=receipt['bytes'] or hashlib.sha256(binary).hexdigest()!=receipt['sha256']:raise RuntimeError('Published binary mismatch')
(stage/'public-verification.json').write_text(json.dumps({'version':version,'url':manifest['url'],'sha256':receipt['sha256'],'bytes':len(binary)},indent=2)+'\n')
subprocess.run(['python3','test-published-update.py','https://github.com/'+repo+'/releases/download/'+channel_tag+'/latest.json','64000',hashlib.sha256((stage/'latest.json').read_bytes()).hexdigest()],cwd=ROOT,check=True)
print('Published and verified: '+manifest['url'],flush=True)
if args.migrate_server:subprocess.run(['python3','release-server.py','--reuse-validation','--publish'],cwd=ROOT,check=True)
