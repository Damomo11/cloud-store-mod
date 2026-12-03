#!/usr/bin/env python3
"""Record the exact universal artifact and source revision validated by the complete test suite."""
import hashlib,json,subprocess,shutil
from build_universal_support import ROOT,WORK,_module
receipt=json.loads((WORK/'build-receipt.json').read_text())
if _module.fingerprint()!=receipt['sourceSha256']:raise RuntimeError('Build is stale')
for game in ('26.1.2','26.3'):
 destination=ROOT/('build' if game=='26.3' else 'build/26.1.2');source=WORK/'native'/game
 shutil.rmtree(destination/'classes',ignore_errors=True);shutil.copytree(source/'classes',destination/'classes');shutil.copy2(source/'classpath.txt',destination/'classpath.txt')
checks=[]
for name,command in [('update-http',['python3','test-update-http.py']),('behavior',['python3','test.py']),('update-matrix',['python3','test-update-matrix.py']),('all-clients',['python3','test-universal.py']),('optional-printers',['python3','test-universal.py','--printer']),('local-schematics',['python3','test-schematic.py'])]:
 log=WORK/('validation-'+name+'.log')
 with log.open('w') as output:r=subprocess.run(command,cwd=ROOT,stdout=output,stderr=subprocess.STDOUT)
 if r.returncode:raise RuntimeError(name+' failed: '+str(log))
 checks.append({'name':name,'log':str(log),'sha256':hashlib.sha256(log.read_bytes()).hexdigest()})
 print(name+' passed',flush=True)
if _module.fingerprint()!=receipt['sourceSha256']:raise RuntimeError('Sources changed during validation')
(WORK/'validation-receipt.json').write_text(json.dumps({'sourceSha256':receipt['sourceSha256'],'jarSha256':receipt['sha256'],'checks':checks},indent=2)+'\n')
