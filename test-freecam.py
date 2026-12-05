#!/usr/bin/env python3
"""Exercise the real freecam controller with offline engine/optional-mod fixtures; no game or network."""
from pathlib import Path
import os, shutil, subprocess
root=Path(__file__).resolve().parent;game=os.environ.get('HUB_MC_TARGET','26.3')
compiled=root/('build' if game=='26.3' else 'build/26.1.2')
cp=str(compiled/'classes')+':'+(compiled/'classpath.txt').read_text().strip()
java=Path.home()/'Library/Application Support/PrismLauncher/java/java-runtime-epsilon/bin'
out=root/'build/freecam-fixture'/game;shutil.rmtree(out,ignore_errors=True);out.mkdir(parents=True)
sources=sorted((root/'src/test/freecam').rglob('*.java'))+[root/'src/main/java/dev/cloudflight/freecam'/p for p in ('FreecamLimits.java','FreecamBridge.java','HubFreecam.java')]
subprocess.run([str(java/'javac'),'--release','25','-encoding','UTF-8','-cp',cp,'-d',str(out),*map(str,sources)],check=True)
subprocess.run([str(java/'java'),'-Djava.awt.headless=true','-cp',str(out)+':'+cp,'dev.cloudflight.FreecamSessionTest'],check=True)
