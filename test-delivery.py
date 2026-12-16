#!/usr/bin/env python3
"""Real supply-controller receipt tests against an offline transport; no game or network."""
from pathlib import Path
from test_targets import compiled_target
import os,subprocess
root=Path(__file__).resolve().parent;game=os.environ.get('HUB_MC_TARGET','26.3');compiled=compiled_target(game)
cp=str(compiled/'classes')+':'+(compiled/'classpath.txt').read_text().strip();java=Path.home()/'Library/Application Support/PrismLauncher/java/java-runtime-epsilon/bin';out=root/'build/delivery-fixture'/game;out.mkdir(parents=True,exist_ok=True)
sources=sorted((root/'src/test/delivery').rglob('*.java'))+[root/'src/main/java/dev/cloudflight'/p for p in ['building/GhastSupply.java','building/GhastWithdrawalReview.java','building/BuildReturns.java','building/BuildReturnTransfer.java','building/BuildProjectData.java','building/GhastStock.java','building/GhastEmptyBoxes.java','building/GhastItemEvidence.java','building/GhastWorkBatch.java','building/GhastDeliveryWindow.java','building/GhastRecovery.java','building/BuildMaterialReply.java','HubCloudApi.java','HubCraftReply.java','HubDeliveryReply.java']]
subprocess.run([str(java/'javac'),'--release','25','-cp',cp,'-d',str(out),*map(str,sources)],check=True)
subprocess.run([str(java/'java'),'-Djava.awt.headless=true','-cp',str(out)+':'+cp,'dev.cloudflight.GhastSupplyDeliveryTest',str(root/'src/test/delivery/fixtures')],check=True)
