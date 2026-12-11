#!/usr/bin/env python3
"""Replay compiled construction stages with isolated input, inventory and receipt boundaries."""
from pathlib import Path
from test_targets import compiled_target
import os
import subprocess
import zipfile

root = Path(__file__).resolve().parent
target = os.environ.get('HUB_MC_TARGET', '26.3')
compiled = compiled_target(target)
classpath = str(compiled / 'classes') + ':' + (compiled / 'classpath.txt').read_text()
java = Path.home() / 'Library/Application Support/PrismLauncher/java/java-runtime-epsilon/bin'
classes = root / 'build/test-builder-control' / target / 'classes'
classes.mkdir(parents=True, exist_ok=True)
shared = root / 'src/test/sim/dev/cloudflight/building'
subprocess.run([str(java / 'javac'), '--release', '25', '-cp', classpath, '-d', str(classes),
                str(root / 'src/test/java/dev/cloudflight/GhastPlacementTest.java'), str(shared / 'SimVanillaData.java')], check=True)
runtime = str(classes) + ':' + classpath
sources = [*sorted((root / 'src/test/builder-control').rglob('*.java')), shared / 'SimBlockItemAccessor.java']
subprocess.run([str(java / 'javac'), '--release', '25', '-cp', runtime, '-d', str(classes), *map(str, sources)], check=True)
agent = Path(os.environ['TSL_TEST_ACCESSOR_AGENT']).resolve(strict=True) if 'TSL_TEST_ACCESSOR_AGENT' in os.environ else classes.parent / 'accessor-agent.jar'
if 'TSL_TEST_ACCESSOR_AGENT' not in os.environ:
    with zipfile.ZipFile(agent, 'w') as archive:
        archive.writestr('META-INF/MANIFEST.MF', 'Manifest-Version: 1.0\nPremain-Class: dev.cloudflight.building.SimBlockItemAccessor\n\n')
subprocess.run([str(java / 'java'), f'-javaagent:{agent}', '-Djava.awt.headless=true', '-cp', runtime, 'dev.cloudflight.GhastBuilderControlTest'], check=True)
