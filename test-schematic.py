#!/usr/bin/env python3
"""Read a known local litematic through the real optional Litematica API, without a client window."""
import gzip,json,shutil,struct,subprocess,zipfile
from pathlib import Path
from build_universal_support import ROOT,WORK,JAVA

def string(s):b=s.encode();return struct.pack('>H',len(b))+b
def tag(t,n,b):return bytes([t])+string(n)+b
def integer(n,v):return tag(3,n,struct.pack('>i',v))
def compound(n,b):return tag(10,n,b+b'\0')
def vector(n,v):return compound(n,b''.join(integer(axis,i) for axis,i in zip(('x','y','z'),v)))
def empty(n):return tag(9,n,b'\x0a'+struct.pack('>i',0))
for game in ['26.1.2','26.3']:
 base=WORK/'native'/game;jars=[Path(p) for p in (base/'classpath.txt').read_text().split(':')]
 cp=[p for p in jars if '/mods/' not in str(p) and '/build/deps/' not in str(p)]
 mc=next(p for p in jars if f'/com/mojang/minecraft/{game}/' in str(p))
 work=WORK/'schematic-test'/game;mods=work/'mods';shutil.rmtree(mods,ignore_errors=True);mods.mkdir(parents=True)
 jar=Path(json.loads((WORK/'build-receipt.json').read_text())['jar']);shutil.copy2(jar,mods/jar.name)
 lock=json.loads((ROOT/f'build-targets/{game}.json').read_text());cache=ROOT/'build/compat-26.1.2/libraries'
 for a in lock['downloads']:
  if a['path'].startswith('mods/') and ('litematica-fabric' in a['path'] or 'malilib-fabric' in a['path'] or a['path']==lock['fabricApi']):shutil.copy2(cache/a['path'],mods/Path(a['path']).name)
 with zipfile.ZipFile(mc) as z:data_version=json.loads(z.read('version.json'))['world_version']
 palette=tag(9,'BlockStatePalette',b'\x0a'+struct.pack('>i',2)+tag(8,'Name',string('minecraft:air'))+b'\0'+tag(8,'Name',string('minecraft:stone'))+b'\0')
 region=vector('Position',(0,0,0))+vector('Size',(1,1,1))+palette+tag(12,'BlockStates',struct.pack('>i',1)+struct.pack('>q',1))+empty('TileEntities')+empty('Entities')+empty('PendingBlockTicks')+empty('PendingFluidTicks')
 body=integer('Version',7)+integer('SubVersion',1)+integer('MinecraftDataVersion',data_version)+compound('Metadata',tag(8,'Name',string('one stone'))+integer('TotalBlocks',1)+integer('TotalVolume',1)+vector('EnclosingSize',(1,1,1)))+compound('Regions',compound('test',region))
 fixture=work/'one-stone.litematic';fixture.write_bytes(gzip.compress(compound('',body)))
 helper=work/'helper';helper.mkdir(exist_ok=True)
 subprocess.run([str(JAVA/'javac'),'--release','21','-cp',':'.join(map(str,cp)),'-d',str(helper),str(ROOT/'tests/SchematicMaterialFixture.java')],check=True)
 with (work/'result.log').open('w') as output:r=subprocess.run([str(JAVA/'java'),'-Xmx768m','-Djava.awt.headless=true','-Dfabric.development=false','-Dfabric.gameJarPath='+str(mc),'-cp',str(helper)+':'+':'.join(map(str,cp)),'SchematicMaterialFixture',str(fixture),'--gameDir',str(work),'--version',game,'--username','LocalParseTest','--accessToken','0'],cwd=work,stdout=output,stderr=subprocess.STDOUT,timeout=120)
 log=(work/'result.log').read_text()
 if r.returncode:raise RuntimeError(game+':\n'+log[-6500:])
 print(next(line for line in log.splitlines() if 'SCHEMATIC_LOCAL_PARSE_OK' in line),flush=True)
