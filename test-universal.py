#!/usr/bin/env python3
"""Verify all exact runtime selections in isolated Fabric loaders; never start a game window."""
import argparse,hashlib,io,json,re,shutil,subprocess,zipfile
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
from build_universal_support import ROOT,WORK,TARGETS,JAVA,CONFIG,OPTIONAL_TARGETS,check_printer_receipt
from compat_source import reflection_map
parser=argparse.ArgumentParser(description=__doc__);parser.add_argument('--minecraft',choices=TARGETS);parser.add_argument('--printer',action='store_true');args=parser.parse_args()
receipt=json.loads((WORK/'build-receipt.json').read_text());jar=Path(receipt['jar'])
if hashlib.sha256(jar.read_bytes()).hexdigest()!=receipt['sha256']:raise ValueError('Universal artifact changed')
with zipfile.ZipFile(jar) as z:
 meta=json.loads(z.read('fabric.mod.json'));index=json.loads(z.read('assets/flight_console/runtime-index.json'))
 if meta['depends']['minecraft']!=TARGETS or set(index)!=set(TARGETS):raise ValueError('Incomplete target matrix')
 paths={row[k] for row in index.values() for k in ('file','common')}
 if (index!=receipt['modules'] or len(paths)!=len(TARGETS)+2 or len(z.namelist())!=len(set(z.namelist()))
     or paths!={p for p in z.namelist() if p.endswith('.jar')} or paths!={r['file'] for r in meta['jars']}):
  raise ValueError('Unexpected or missing nested module')
 def module(row,key,digest):
  blob=z.read(row[key])
  if hashlib.sha256(blob).hexdigest()!=row[digest]:raise ValueError('Module digest mismatch')
  with zipfile.ZipFile(io.BytesIO(blob)) as m:
   if len(m.namelist())!=len(set(m.namelist())):raise ValueError('Duplicate module entries')
   return {n:m.read(n) for n in m.namelist()}
 for i,game in enumerate(TARGETS,1):
  runtime=module(index[game],'file','sha256')
  common=module(index[game],'common','commonSha256')
  metadata=json.loads(runtime['fabric.mod.json']);stamp=json.loads(runtime['assets/flight_console/build-target.json'])
  shared=json.loads(common['fabric.mod.json'])
  prefix,number=('1.','1') if game.startswith('1.') else ('26.','2')
  release=receipt['version']+'.'+number
  if (metadata['id']!='flight_console_runtime' or metadata['depends']['minecraft']!=game or metadata['version']!=receipt['version']+'.'+str(i)
      or stamp!={'minecraft':game,'version':receipt['version'],'sourceSha256':receipt['sourceSha256']}):
   raise ValueError('Wrong or stale module '+game)
  if (shared['id']!='flight_console_common' or shared['version']!=release or metadata['depends']['flight_console_common']!='='+release
      or shared['depends']['minecraft']!=[g for g in TARGETS if g.startswith(prefix)] or set(runtime)&set(common)!={'fabric.mod.json'}
      or any('/mixin/' in name for name in common) or 'mixins' in shared or 'entrypoints' in shared):
   raise ValueError('Incompatible common module '+game)
  for name,data in {**common,**runtime}.items():
   if name.endswith('.jar') or name.endswith('.class') and any(tag in data for tag in (b'jdbc:sqlite:',b'org.sqlite.JDBC',b'java/sql/')):
    raise ValueError('Unexpected library dependency: '+game+'/'+name)
   if name.endswith('.class') and int.from_bytes(data[6:8],'big')>(65 if game.startswith('1.') else 69):raise ValueError('Unsupported Java bytecode: '+game+'/'+name)

def check(game):
 work=WORK/'smoke'/game/('printer' if args.printer else 'core');mods=work/'mods';shutil.rmtree(mods,ignore_errors=True);mods.mkdir(parents=True)
 shutil.copy2(jar,mods/jar.name)
 if game.startswith('1.'):
  base=WORK/'legacy-probe'/game;cache=Path.home()/'.gradle/caches/fabric-loom'/game
  cp=[Path(p) for p in (base/'compile-classpath.txt').read_text().split(':') if 'minecraftMaven' not in p and 'remapped_mods' not in p and 'fabric-api' not in p]
  mapping=work/'intermediary.jar'
  with zipfile.ZipFile(mapping,'w') as z:z.write(cache/'intermediary-v2.tiny','mappings/mappings.tiny')
  # Tests also inspect removed hooks on classes no longer referenced by production sources.
  named_mapping=next(cache.glob('loom.mappings.*/mappings.tiny'))
  (work/'test-class-map.json').write_text(json.dumps(reflection_map(named_mapping,(ROOT/'src/test/compat/UniversalLinkSmoke.java').read_text())))
  mc=cache/'minecraft-client.jar';cp += [mapping,mc]
  api=work/'fabric-api.jar';a=CONFIG['targets'][game]['fabricApi']
  if not api.exists() or hashlib.sha512(api.read_bytes()).hexdigest()!=a['sha512']:
   subprocess.run(['curl','-fsSL','--proto','=https','--connect-timeout','10','--max-time','120','--retry','2','-o',str(api),a['url']],check=True)
  if api.stat().st_size!=a['size'] or hashlib.sha512(api.read_bytes()).hexdigest()!=a['sha512']:raise ValueError('Fabric API checksum mismatch')
  optional=[]
 else:
  jars=[Path(p) for p in (WORK/'native'/game/'classpath.txt').read_text().split(':')]
  cp=[p for p in jars if '/mods/' not in str(p) and '/build/deps/' not in str(p)]
  mc=next(p for p in jars if f'/com/mojang/minecraft/{game}/' in str(p))
  lock=json.loads((ROOT/f'build-targets/{game}.json').read_text());cache=ROOT/'build/compat-26.1.2/libraries';api=cache/lock['fabricApi']
  optional=[cache/a['path'] for a in lock['downloads'] if a['path'].startswith('mods/') and a['path']!=lock['fabricApi']]
  # No compatible EMT release has been verified for 26.2: projection import still works without a printer.
  if game=='26.2':optional=[p for p in optional if 'printer' not in p.name.lower()]
 shutil.copy2(api,mods/'fabric-api.jar')
 if args.printer:
  for p in optional:shutil.copy2(p,mods/p.name)
  if game in ('26.1.2','26.3'):
   # This fault injection needs EMT's actual ConfigExtension mixin, not untransformed classpath classes.
   tests=work/'stop-test';tests.mkdir(exist_ok=True)
   native=WORK/'native'/game;test_cp=str(native/'classes')+':'+(native/'classpath.txt').read_text()
   test_sources=[ROOT/'src/test/java/dev/cloudflight'/name for name in ('GhastPrinterStopTest.java','GhastPlacementTest.java','building/BuildObserverInputTest.java')]
   test_sources.append(ROOT/'src/test/sim/dev/cloudflight/building/SimVanillaData.java')
   r=subprocess.run([str(JAVA/'javac'),'--release','25','-cp',test_cp,'-d',str(tests),*map(str,test_sources)],capture_output=True,text=True)
   if r.returncode:raise RuntimeError(r.stderr)
   with zipfile.ZipFile(mods/'building-stop-test.jar','w') as test_mod:
    test_mod.writestr('fabric.mod.json',json.dumps({'schemaVersion':1,'id':'building_stop_test','version':'1.0.0','environment':'client'}))
    for file in tests.rglob('*.class'):test_mod.write(file,file.relative_to(tests).as_posix())
 helper=work/'helper';helper.mkdir(exist_ok=True)
 r=subprocess.run([str(JAVA/'javac'),'--release','21','-cp',':'.join(map(str,cp)),'-d',str(helper),str(ROOT/'src/test/compat/UniversalLinkSmoke.java')],capture_output=True,text=True)
 if r.returncode:raise RuntimeError(r.stderr[:2000])
 with (work/'result.log').open('w') as output:
  r=subprocess.run([str(JAVA/'java'),'-Xmx768m','-Djava.awt.headless=true','-Dfabric.development=false','-Dfabric.gameJarPath='+str(mc),'-Dtslhub.smokeClassMap='+str(work/'test-class-map.json'),'-cp',str(helper)+':'+':'.join(map(str,cp)),'UniversalLinkSmoke','--gameDir',str(work),'--version',game,'--username','UniversalTest','--accessToken','0'],cwd=work,stdout=output,stderr=subprocess.STDOUT,timeout=150)
 log=(work/'result.log').read_text()
 marker=re.search(r'\bUNIVERSAL_LINK_OK game='+re.escape(game)+r' printerInstalled=(true|false) .*',log)
 if r.returncode or not marker:raise RuntimeError(game+' failed:\n'+log[-7000:])
 installed=marker[1]=='true'
 result={'minecraft':game,'printerRequested':args.printer,'printerInstalled':installed,'printer':installed,'passed':True}
 check_printer_receipt(result,args.printer)
 print(marker[0],flush=True)
 return result
targets=[args.minecraft] if args.minecraft else (OPTIONAL_TARGETS if args.printer else TARGETS)
with ThreadPoolExecutor(max_workers=2) as pool:results=list(pool.map(check,targets))
(WORK/('test-printer-receipt.json' if args.printer else 'test-receipt.json')).write_text(json.dumps({'sha256':receipt['sha256'],'results':results},indent=2)+'\n')
