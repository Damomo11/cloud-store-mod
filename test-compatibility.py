#!/usr/bin/env python3
"""Load the built mod through real Fabric in an isolated folder, without launching a game window."""
from pathlib import Path
import argparse
import json
import os
import shutil
import subprocess
root = Path(__file__).resolve().parent
parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument('--minecraft', choices=('26.1.2','26.3'), required=True)
parser.add_argument('--printer', action='store_true')
args = parser.parse_args()
target = args.minecraft
compiled = root / ('build' if target == '26.3' else 'build/26.1.2')
jars = [Path(x) for x in (compiled / 'classpath.txt').read_text().split(':')]
java = Path.home() / 'Library/Application Support/PrismLauncher/java/java-runtime-epsilon/bin'
work = root / 'build/compatibility-smoke' / target / ('printer' if args.printer else 'core')
classes = work / 'helper-classes'
classes.mkdir(parents=True, exist_ok=True)
game = work / 'game'
mods = game / 'mods'
mods.mkdir(parents=True, exist_ok=True)
version = json.loads((root / 'src/main/resources/fabric.mod.json').read_text())['version']
jar = root / f'dist/muyu-hub-{version}+mc{target}.jar'
shutil.copy2(jar,mods / jar.name)
if target == '26.1.2':
    deps = root / 'build/compat-26.1.2/libraries/mods'
    api = next(deps.glob('fabric-api-*.jar'))
    optional = [*deps.glob('litematica-fabric-*.jar'), *deps.glob('malilib-fabric-*.jar'), deps / 'litematica-printer-EMT-26.1.2.jar']
else:
    deps = Path.home() / 'Library/Application Support/PrismLauncher/instances/Minecraft 26.3/.minecraft/mods'
    api = deps / 'fabric-api-0.166.2+26.3.jar'
    optional = [*deps.glob('litematica-fabric-*.jar'), *deps.glob('malilib-fabric-*.jar'), root.parent / 'output/litematica-printer-emt-26.3-20261201/dist/litematica-printer-EMT-26.3-inner.jar']
shutil.copy2(api,mods / api.name)
if args.printer:
    for path in optional:
        shutil.copy2(path,mods / path.name)
classpath = ':'.join(map(str,jars))
subprocess.run([str(java / 'javac'), '--release','25','-cp',classpath,'-d',str(classes),str(root / 'src/test/compat/FabricLinkSmoke.java')],check=True)
# Only loader and game libraries belong on the parent class path. Fabric discovers mods and nested jars itself.
runtime = [p for p in jars if '/mods/' not in str(p) and '/build/deps/' not in str(p) and '/output/' not in str(p)]
mc = next(p for p in jars if f'/com/mojang/minecraft/{target}/' in str(p))
command = [str(java / 'java'), '-Xmx1G', '-Djava.awt.headless=true', '-Dfabric.gameJarPath='+str(mc),
           '-Dfabric.development=false', '-cp',str(classes)+':'+':'.join(map(str,runtime)),
           'FabricLinkSmoke',str(jar),str(args.printer).lower(),'--gameDir',str(game),'--version',target,
           '--username','CompatibilityTest','--accessToken','0']
with (work / 'result.log').open('w') as output:
    result = subprocess.run(command,cwd=game,stdout=output,stderr=subprocess.STDOUT,timeout=90)
print((work / 'result.log').read_text()[-10000:])
raise SystemExit(result.returncode)
