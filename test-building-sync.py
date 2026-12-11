#!/usr/bin/env python3
"""Real asynchronous project synchronizer with isolated game/HTTP boundaries. Never connects to a server."""
from pathlib import Path
from test_targets import compiled_target
import os, shutil, subprocess
root=Path(__file__).resolve().parent;target=os.environ.get('HUB_MC_TARGET','26.3')
compiled=compiled_target(target)
cp=str(compiled/'classes')+':'+(compiled/'classpath.txt').read_text().strip()
java=Path.home()/'Library/Application Support/PrismLauncher/java/java-runtime-epsilon/bin'
out=root/'build/project-sync-fixture'/target
if out.exists():shutil.rmtree(out)
out.mkdir(parents=True)
sources=[*sorted((root/'src/test/project-sync').rglob('*.java')),*[root/'src/main/java/dev/cloudflight'/path for path in ('HubProjectSync.java','building/BuildProjectData.java','building/BuildSharedProjects.java','building/BuildCheckCache.java')]]
subprocess.run([str(java/'javac'),'--release','25','-cp',cp,'-d',str(out),*map(str,sources)],check=True)
subprocess.run([str(java/'java'),'-Djava.awt.headless=true','-cp',str(out)+':'+cp,'dev.cloudflight.HubProjectSyncTest'],check=True)
