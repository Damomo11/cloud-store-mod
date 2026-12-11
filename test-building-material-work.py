#!/usr/bin/env python3
"""Exercise the real cloud-craft queue with an offline transport, never a game or network."""
from pathlib import Path
from test_targets import compiled_target
import os,shutil,subprocess
root=Path(__file__).resolve().parent
game=os.environ.get('HUB_MC_TARGET','26.3')
compiled=compiled_target(game)
classpath=str(compiled/'classes')+':'+(compiled/'classpath.txt').read_text().strip()
java=Path.home()/'Library/Application Support/PrismLauncher/java/java-runtime-epsilon/bin'
output=root/'build/material-work-fixture'/game
if output.exists():shutil.rmtree(output)
output.mkdir(parents=True,exist_ok=True)
sources=sorted((root/'src/test/material-work').rglob('*.java'))+[root/'src/main/java/dev/cloudflight/building/BuildMaterialWork.java',root/'src/main/java/dev/cloudflight/building/BuildCraftDependencies.java',root/'src/main/java/dev/cloudflight/building/BuildMaterialReply.java',root/'src/main/java/dev/cloudflight/HubCraftReply.java']
subprocess.run([str(java/'javac'),'--release','25','-cp',classpath,'-d',str(output),*map(str,sources)],check=True)
subprocess.run([str(java/'java'),'-Djava.awt.headless=true','-cp',str(output)+':'+classpath,'dev.cloudflight.BuildMaterialWorkTest'],check=True)
