#!/usr/bin/env python3
"""Load freshly compiled, exploded test mods in Knot. No distribution or client installation."""
import argparse
import json
import os
from pathlib import Path
import shutil
import subprocess
from tempfile import TemporaryDirectory

from build_universal_support import JAVA, ROOT, WORK


def check(game):
    target = WORK / 'native' / game
    jars = [Path(name) for name in (target / 'classpath.txt').read_text().strip().split(os.pathsep)]
    dependencies = os.pathsep.join(map(str, jars))
    output = ROOT / 'build/emt-validation' / game
    output.mkdir(exist_ok=True, parents=True)
    tests = ROOT / 'src/test'
    with TemporaryDirectory(dir=output) as directory:
        work = Path(directory)
        classes = work / 'runtime'
        shutil.copytree(ROOT / 'src/main/resources', classes)
        sources = {}
        for source in ('main', 'versions/26.3' if game == '26.3' else 'versions/26.1.2', 'versions/' + game):
            folder = ROOT / 'src' / source / 'java'
            sources.update((path.relative_to(folder), path) for path in folder.rglob('*.java'))
        compiler = [JAVA / 'javac', '-proc:none', '--release', '25', '-encoding', 'UTF-8']
        subprocess.run([*compiler, '-cp', dependencies, '-d', classes, *sources.values(),
                        target / 'src/java/dev/cloudflight/BuildTarget.java'], check=True)
        meta = json.loads((classes / 'fabric.mod.json').read_text())
        meta['id'] = 'flight_console_runtime'
        meta['depends']['minecraft'] = game
        meta.pop('jars', None)
        (classes / 'fabric.mod.json').write_text(json.dumps(meta))
        mixin_file = classes / 'muyu-flight.mixins.json'
        mixins = json.loads(mixin_file.read_text())
        if game != '26.3':
            for name in ('LegacyProjectionSaveMixin', 'GhastMiningGuardMixin'):
                mixins['client'].remove(name)
            mixins['client'] += [path.stem for path in sorted((ROOT / 'src/versions/26.1.2/java/dev/cloudflight/mixin').glob('NativePrinter*Mixin.java'))]
            mixin_file.write_text(json.dumps(mixins))
        mods = work / 'mods'
        mods.mkdir()
        optional = []
        for jar in jars:
            if '/mods/' in str(jar) and not (game == '26.2' and 'printer' in jar.name.lower()):
                if any(name in jar.name.lower() for name in ('litematica', 'malilib', 'tweakeroo')):
                    optional.append(jar)
                else:
                    shutil.copy2(jar, mods / jar.name)
        libraries = [jar for jar in jars if '/mods/' not in str(jar) and '/build/deps/' not in str(jar)]
        helper = work / 'helper'
        subprocess.run([*compiler, '-cp', dependencies, '-d', helper, tests / 'compat/UniversalLinkSmoke.java',
                        tests / 'compat/PrinterBackendLink.java', tests / 'compat/OptionalModsLink.java'], check=True)
        minecraft = next(jar for jar in libraries if f'/com/mojang/minecraft/{game}/' in str(jar))
        command = [JAVA / 'java', '-ea', '-Xmx1G', '-Djava.awt.headless=true', '-Dfabric.development=false',
                   f'-Dfabric.gameJarPath={minecraft}', f'-Dfabric.addMods={classes}', '-cp', os.pathsep.join(map(str, [helper, *libraries]))]
        arguments = ['--gameDir', work, '--version', game, '--username', 'PrinterTest', '--accessToken', '0']

        def launch(name, launcher, flags=()):
            log = output / (name + '.log')
            with log.open('w') as stream:
                result = subprocess.run([*command, *flags, launcher, *arguments], cwd=work, stdout=stream, stderr=subprocess.STDOUT, timeout=180)
            if result.returncode:
                raise RuntimeError(f'{game} {name}: {log}\n{log.read_text()[-4000:]}')
            print(game, log.read_text().splitlines()[-1], flush=True)

        runtime = str(classes) + os.pathsep + dependencies
        if game != '26.2':
            suite = tests / 'java/dev/cloudflight'
            subprocess.run([*compiler, '-cp', runtime, '-d', classes, suite / 'GhastPrinterStopTest.java', suite / 'GhastPlacementTest.java',
                            suite / 'building/BuildObserverInputTest.java', tests / 'sim/dev/cloudflight/building/SimVanillaData.java'], check=True)
        launch('universal-link-without-optional', 'OptionalModsLink')
        for jar in optional:
            shutil.copy2(jar, mods / jar.name)
        launch('universal-link', 'UniversalLinkSmoke', ['-Dtslhub.explodedTest=true'])
        fixtures = work / 'fixtures'
        cases = tests / 'compat' / ('NativeBackendTest.java' if game == '26.2' else 'EmtBackendTest.java')
        ports = [path for path in sorted((tests / 'sim').rglob('*.java')) if path.name != 'DataManager.java']
        subprocess.run([*compiler, '-cp', runtime, '-d', fixtures, *ports, tests / 'compat/BackendTestFixture.java', cases], check=True)
        (fixtures / 'dev/cloudflight/building/GhastPrinter.class').unlink()
        shutil.copytree(fixtures, classes, dirs_exist_ok=True)
        launch('backend', 'PrinterBackendLink', ['-Dmixin.debug.export=true'])


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--minecraft', required=True, choices=('26.3', '26.1.2', '26.2'))
    check(parser.parse_args().minecraft)
