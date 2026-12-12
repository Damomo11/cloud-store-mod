#!/usr/bin/env python3
"""Run the real building dashboard/modal with an offline shell; no game window or network."""
from pathlib import Path
from test_targets import compiled_target
import os, subprocess
root=Path(__file__).resolve().parent;game=os.environ.get('HUB_MC_TARGET','26.3');compiled=compiled_target(game)
cp=str(compiled/'classes')+':'+(compiled/'classpath.txt').read_text().strip();java=Path.home()/'Library/Application Support/PrismLauncher/java/java-runtime-epsilon/bin';out=root/'build/build-ui-fixture'/game;out.mkdir(parents=True,exist_ok=True)
sources=sorted((root/'src/test/build-ui').rglob('*.java'))+[root/'src/main/java/dev/cloudflight'/p for p in ('ui/building/BuildView.java','ui/building/BuildTypeModal.java','ui/settings/BuildSettings.java','ui/building/BuildCreateModal.java','ui/building/BuildInfoModal.java','ui/building/BuildMaterialsModal.java','ui/building/BuildMaterialEditModal.java','building/BuildMaterialRules.java','ui/building/BuildDeliveryModal.java','ui/shell/HubSessionState.java','building/BuildWorkflow.java','building/BuildProjectData.java','building/BuildProjectionLease.java','building/BuildCheckCache.java','compat/AutomationCameraGuard.java')]
subprocess.run([str(java/'javac'),'--release','25','-cp',cp,'-d',str(out),*map(str,sources)],check=True)
subprocess.run([str(java/'java'),'-Djava.awt.headless=true','-cp',str(out)+':'+cp,'dev.cloudflight.BuildUiFlowTest'],check=True)

subprocess.run([str(java/'java'),'-Djava.awt.headless=true','-cp',str(out)+':'+cp,'dev.cloudflight.ui.settings.BuildSettingsFlowTest'],check=True)
