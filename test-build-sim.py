#!/usr/bin/env python3
"""Closed-loop, headless construction replays. Uses only the offline target classpaths."""
import argparse
import os
import shutil
import tempfile
import zipfile
from pathlib import Path
import subprocess

root = Path(__file__).resolve().parent
parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument('--minecraft', choices=('26.3', '26.1.2', 'all'), default='26.3')
parser.add_argument('--scenario', choices=('all', 'environment', 'normal', 'tricky_blocks', 'stateless_recovery', 'executor_interactions', 'mining_tools', 'fault_storm', 'supply_refill', 'supply_regressions', 'route_regressions', 'layer_optimizations', 'checkpoint_c', 'redline_l3', 'fuzz'), default='all')
parser.add_argument('--seeds', type=int, default=24)
parser.add_argument('--max-ticks', type=int, default=25000)
parser.add_argument('--litematic', type=Path)
parser.add_argument('--latency', metavar='MIN:MAX', help='override packet delay in ticks (0–5)')
parser.add_argument('--loss', type=float, help='override independent packet/echo loss probability (0–1)')
args = parser.parse_args()
if args.seeds < 1 or args.max_ticks < 1:
    parser.error('seeds and max-ticks must be positive')
if args.litematic and not args.litematic.is_file():
    parser.error('litematic file not found')
network = []
if args.latency is not None:
    try:
        minimum, maximum = map(int, args.latency.split(':'))
    except ValueError:
        parser.error('latency must be MIN:MAX')
    if not 0 <= minimum <= maximum <= 5:
        parser.error('latency must be between 0 and 5 ticks')
    network.extend([f'-Dsim.minDelay={minimum}', f'-Dsim.maxDelay={maximum}'])
if args.loss is not None:
    if not 0 <= args.loss <= 1:
        parser.error('loss must be between 0 and 1')
    network.append(f'-Dsim.loss={args.loss}')

java = Path.home() / 'Library/Application Support/PrismLauncher/java/java-runtime-epsilon/bin'
for target in (('26.3', '26.1.2') if args.minecraft == 'all' else (args.minecraft,)):
    compiled = root / ('build' if target == '26.3' else 'build/26.1.2')
    dependencies = (compiled / 'classpath.txt').read_text().strip()
    output = root / 'build/build-sim' / target
    output.mkdir(parents=True, exist_ok=True)
    compiler = [str(java / 'javac'), '--release', '25', '-encoding', 'UTF-8', '-proc:none']
    with tempfile.TemporaryDirectory(dir=output) as temporary:
        work = Path(temporary)
        production = work / 'production'
        # BuildTarget contains just the two constants generated for this Minecraft version.
        target_class = Path('dev/cloudflight/BuildTarget.class')
        (production / target_class.parent).mkdir(parents=True)
        shutil.copy2(compiled / 'classes' / target_class, production / target_class)
        cp = str(production) + os.pathsep + dependencies
        sources = {}
        for folder in (root / 'src/main/java', root / 'src/versions' / target / 'java'):
            sources.update((path.relative_to(folder), path) for path in folder.rglob('*.java'))
        subprocess.run([*compiler, '-cp', cp, '-d', production, *sorted(sources.values())], check=True)
        fixtures = work / 'fixtures'
        fixtures.mkdir()
        subprocess.run([*compiler, '-cp', cp, '-d', fixtures, *sorted((root / 'src/test/sim').rglob('*.java'))], check=True)
        agent = work / 'accessor-agent.jar'
        with zipfile.ZipFile(agent,'w') as archive:
            archive.writestr('META-INF/MANIFEST.MF','Manifest-Version: 1.0\nPremain-Class: dev.cloudflight.building.SimBlockItemAccessor\n\n')
        runtime = os.pathsep.join([str(fixtures), str(root / 'src/main/resources'), cp])
        print(f'BuildSim Minecraft {target}', flush=True)
        subprocess.run([str(java / 'java'), '-ea', f'-javaagent:{agent}', '-Djava.awt.headless=true', *network, '-cp', runtime,
                        'dev.cloudflight.building.BuildSimEngine', args.scenario, str(args.seeds), str(args.max_ticks),
                        *([str(args.litematic.resolve())] if args.litematic else [])], cwd=work, check=True)
