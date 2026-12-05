#!/usr/bin/env python3
"""Build one universal TSL Hub package; explicit native targets remain available for development."""
import argparse
import importlib.util
import json
import hashlib
from pathlib import Path
import shutil
import subprocess
import zipfile
from installer import install

root = Path(__file__).resolve().parent
parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument('--prism', type=Path, default=Path.home() / 'Library/Application Support/PrismLauncher')
parser.add_argument('--minecraft', choices=('26.1.2', '26.3', 'all'), default='all')
parser.add_argument('--instance', default='Minecraft 26.3')
parser.add_argument('--install', action='store_true')
args = parser.parse_args()
if args.install and args.minecraft == 'all':
    parser.error('Installation requires --minecraft and the matching --instance; default builds never install')
if args.minecraft == 'all':
    subprocess.run(['python3',str(root / 'build-universal.py')],check=True,cwd=root)
    raise SystemExit(0)
java = args.prism / 'java/java-runtime-epsilon/bin'
mods = args.prism / 'instances' / args.instance / '.minecraft/mods'
def source_fingerprint():
    digest = hashlib.sha256()
    for base in ('src/main', 'src/versions'):
        for path in sorted((root / base).rglob('*')):
            if path.is_file():
                digest.update(path.relative_to(root).as_posix().encode() + b'\0' + path.read_bytes() + b'\0')
    return digest.hexdigest()


source_sha = source_fingerprint()
metadata = json.loads((root / 'src/main/resources/fabric.mod.json').read_text())
sqlite = root / 'build/deps/sqlite-jdbc-3.49.1.0.jar'
sqlite.parent.mkdir(parents=True, exist_ok=True)
if not sqlite.is_file():
    for mod in mods.glob('moar-*.jar'):
        with zipfile.ZipFile(mod) as archive:
            nested = 'META-INF/jars/' + sqlite.name
            if nested in archive.namelist():
                sqlite.write_bytes(archive.read(nested))
                break
if not sqlite.is_file():
    parser.error('Missing sqlite-jdbc-3.49.1.0.jar for the bundled construction journal')


def dependencies(target):
    if target == '26.1.2':
        spec = importlib.util.spec_from_file_location('hub_build_dependencies', root / 'build-dependencies.py')
        module = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(module)
        return module.prepare(root, args.prism, target)
    api = mods / 'fabric-api-0.166.2+26.3.jar'
    deps = root / 'build/deps/26.3'
    if deps.exists():
        shutil.rmtree(deps)
    deps.mkdir(parents=True)
    with zipfile.ZipFile(api) as archive:
        for name in archive.namelist():
            if name.startswith('META-INF/jars/') and name.endswith('.jar'):
                (deps / Path(name).name).write_bytes(archive.read(name))
    jars = [p for p in sorted((args.prism / 'libraries').rglob('*.jar'))
            if '/com/mojang/minecraft/' not in str(p) or '/26.3/' in str(p)]
    jars += sorted(deps.glob('*.jar'))
    spec = importlib.util.spec_from_file_location('hub_build_dependencies', root / 'build-dependencies.py')
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    jars.append(module.mixin_extras(jars, deps))
    for pattern in ('litematica-fabric-*.jar', 'malilib-fabric-*.jar'):
        matches = sorted(mods.glob(pattern))
        if len(matches) != 1:
            parser.error(f'Expected one compile-time {pattern} in {mods}')
        jars.append(matches[0])
    printer = root.parent / 'output/litematica-printer-emt-26.3-20261201/dist/litematica-printer-EMT-26.3-inner.jar'
    if not printer.is_file():
        parser.error('Missing EMT 26.3 compatibility build')
    return jars + [printer]


def build(target):
    jars = dependencies(target) + [sqlite]
    classpath = ':'.join(str(path) for path in jars)
    work = root / ('build' if target == '26.3' else 'build/26.1.2')
    work.mkdir(parents=True, exist_ok=True)
    (work / 'classpath.txt').write_text(classpath)
    classes = work / 'classes'
    if classes.exists():
        shutil.rmtree(classes)
    classes.mkdir()
    overlay = root / 'src/versions' / target / 'java'
    overrides = {p.relative_to(overlay) for p in overlay.rglob('*.java')}
    main = root / 'src/main/java'
    sources = [p for p in sorted(main.rglob('*.java')) if p.relative_to(main) not in overrides]
    sources += sorted(overlay.rglob('*.java'))
    generated = work / 'generated/dev/cloudflight/BuildTarget.java'
    generated.parent.mkdir(parents=True, exist_ok=True)
    generated.write_text('package dev.cloudflight;\npublic final class BuildTarget {\n'
                         f' public static final String MINECRAFT = "{target}";\n'
                         ' public static final String UPDATE_SOURCE = "https://101.42.109.219/tsl-hub/universal/latest.json";\n'
                         ' private BuildTarget() {}\n}\n')
    sources.append(generated)
    subprocess.run([str(java / 'javac'), '--release', '25', '-encoding', 'UTF-8', '-cp', classpath,
                    '-d', str(classes), *map(str, sources)], check=True)
    shutil.copytree(root / 'src/main/resources', classes, dirs_exist_ok=True)
    meta = dict(metadata)
    meta['depends'] = {**metadata['depends'], 'minecraft': target}
    (classes / 'fabric.mod.json').write_text(json.dumps(meta, ensure_ascii=False, indent=2) + '\n')
    if target == '26.1.2':
        mixins = json.loads((classes / 'muyu-flight.mixins.json').read_text())
        mixins['client'].remove('LegacyProjectionSaveMixin')
        mixins['client'].remove('GhastMiningGuardMixin')
        mixins['client'] += ['NativePrinterPermissionMixin', 'NativePrinterSelectionMixin',
                             'NativePrinterQueueMixin', 'NativePrinterRefillMixin', 'NativePrinterMiningMixin']
        (classes / 'muyu-flight.mixins.json').write_text(json.dumps(mixins, indent=2) + '\n')
        (classes / 'dev/cloudflight/mixin/LegacyProjectionSaveMixin.class').unlink()
        (classes / 'dev/cloudflight/mixin/GhastMiningGuardMixin.class').unlink()
    if source_fingerprint() != source_sha:
        raise RuntimeError('Sources changed during the build; rebuild both targets')
    (classes / 'assets/flight_console/build-target.json').write_text(json.dumps({
        'minecraft': target, 'version': metadata['version'], 'sourceSha256': source_sha}, indent=2) + '\n')
    dist = root / f'dist/muyu-hub-{metadata["version"]}+mc{target}.jar'
    dist.parent.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(dist, 'w', zipfile.ZIP_DEFLATED) as archive:
        for path in sorted(classes.rglob('*')):
            if path.is_file():
                archive.write(path, path.relative_to(classes))
        archive.write(sqlite, 'META-INF/jars/' + sqlite.name)
    print(dist, flush=True)
    if args.install:
        existing = install(dist, mods, root / 'build/install-backups')
        print(json.dumps({'installed': str(existing), 'bytes': existing.stat().st_size}, ensure_ascii=False))


for target in (('26.3', '26.1.2') if args.minecraft == 'all' else (args.minecraft,)):
    build(target)
