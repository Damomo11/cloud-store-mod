#!/usr/bin/env python3
"""Verify public GitHub downloads through the exact production Java transport and system TLS trust."""
from pathlib import Path
import subprocess,sys
root=Path(__file__).resolve().parent;java=Path.home()/'Library/Application Support/PrismLauncher/java/java-runtime-epsilon/bin';out=root/'build/update-http-test/published-classes';out.mkdir(parents=True,exist_ok=True)
sources=[root/'src/main/java/dev/cloudflight'/p for p in ['HubUpdateTransport.java','BoundedBodyHandler.java']]+[root/'tests/PublishedUpdateTest.java']
subprocess.run([str(java/'javac'),'--release','21','-d',str(out),*map(str,sources)],check=True)
subprocess.run([str(java/'java'),'-cp',str(out),'dev.cloudflight.PublishedUpdateTest',*sys.argv[1:]],check=True,timeout=150)
