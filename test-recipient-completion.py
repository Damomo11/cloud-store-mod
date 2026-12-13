#!/usr/bin/env python3
"""Check the real warehouse input and completion state without a game window or network."""
from pathlib import Path
import subprocess
from test_targets import TARGETS, compiled_target

root = Path(__file__).resolve().parent
java = Path.home() / 'Library/Application Support/PrismLauncher/java/java-runtime-epsilon/bin'
sources = [root / name for name in (
    'src/main/java/dev/cloudflight/ui/warehouse/WarehouseView.java',
    'src/main/java/dev/cloudflight/ui/warehouse/PlayerIdSuggestions.java',
    'src/test/java/dev/cloudflight/ui/warehouse/PlayerIdSuggestionsTest.java',
)]
for game in TARGETS:
    compiled = compiled_target(game)
    classpath = str(compiled / 'classes') + ':' + (compiled / 'classpath.txt').read_text().strip()
    output = root / 'build/recipient-completion-check' / game
    output.mkdir(parents=True, exist_ok=True)
    print('Checking recipient completion on Minecraft', game, flush=True)
    result = subprocess.run([str(java / 'javac'), '--release', '25', '-encoding', 'UTF-8', '-proc:none',
                             '-cp', classpath, '-d', str(output), *map(str, sources)])
    if result.returncode:
        raise SystemExit(result.returncode)
    result = subprocess.run([str(java / 'java'), '-Djava.awt.headless=true', '-cp', str(output) + ':' + classpath,
                             'dev.cloudflight.ui.warehouse.PlayerIdSuggestionsTest'])
    if result.returncode:
        raise SystemExit(result.returncode)
