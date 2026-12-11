#!/usr/bin/env python3
"""Exercise the real release-history widget with an offline renderer; no game window or network."""
from pathlib import Path
from test_targets import compiled_target
import os,subprocess
root=Path(__file__).resolve().parent;game=os.environ.get('HUB_MC_TARGET','26.3');compiled=compiled_target(game)
cp=str(compiled/'classes')+':'+(compiled/'classpath.txt').read_text().strip();java=Path.home()/'Library/Application Support/PrismLauncher/java/java-runtime-epsilon/bin';out=root/'build/update-history-fixture'/game;out.mkdir(parents=True,exist_ok=True)
sources=sorted((root/'src/test/update-history').rglob('*.java'))+[root/'src/main/java/dev/cloudflight'/p for p in ('ui/settings/UpdateHistoryScroll.java','ui/widget/UpdateHistoryList.java')]
subprocess.run([str(java/'javac'),'--release','25','-cp',cp,'-d',str(out),*map(str,sources)],check=True)
subprocess.run([str(java/'java'),'-Djava.awt.headless=true','-cp',str(out)+':'+cp,'dev.cloudflight.UpdateHistoryListTest'],check=True)
