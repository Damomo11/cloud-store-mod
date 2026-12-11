#!/usr/bin/env python3
"""Stage a mod catalog from read-only input JARs; publish only with --publish."""
import argparse
import fnmatch
import importlib.util
import json
import re
import subprocess
import tarfile
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent
PRISM = Path.home() / 'Library/Application Support/PrismLauncher'
SOURCE = PRISM / 'instances/Minecraft 26.3(1)/.minecraft/mods'
DEPLOY = ROOT / 'deploy-mod-catalog.py'
spec = importlib.util.spec_from_file_location('mod_catalog_deploy', DEPLOY)
catalog = importlib.util.module_from_spec(spec)
spec.loader.exec_module(catalog)


def stage_catalog(config, source, stage_dir):
    source = source.resolve(strict=True)
    stage_dir = stage_dir.resolve()
    if stage_dir.is_relative_to(source) or stage_dir.is_relative_to(PRISM.resolve()):
        raise ValueError('The staging directory must be outside the source and PrismLauncher')
    with config.open('rb') as stream:
        spec = json.loads(stream.read(catalog.MAX_JSON + 1))
    if not isinstance(spec['mods'], list) or not 1 <= len(spec['mods']) <= catalog.MAX_MODS:
        raise ValueError('Invalid catalog configuration size')
    candidates = sorted(path for path in source.iterdir() if not path.is_symlink() and path.is_file() and catalog.jar_name(path.name))
    rows, payload = [], {}
    total = 0
    for entry in spec['mods']:
        found = [path for path in candidates if fnmatch.fnmatchcase(path.name, entry['filePattern'])]
        if len(found) != 1:
            raise ValueError(f'Expected exactly one source JAR for {entry["id"]}, found {len(found)}')
        path = found[0]
        with path.open('rb') as stream:
            data = stream.read(catalog.MAX_JAR + 1)
        total += len(data)
        if not 0 < len(data) <= catalog.MAX_JAR or total > 4 * catalog.MAX_JAR - 2 * catalog.MAX_JSON:
            raise ValueError(f'Invalid JAR or archive size: {path.name}')
        row = {key: value for key, value in entry.items() if key != 'filePattern'}
        row.update(fileName=path.name, url=catalog.BASE_URL + path.name, sha256=catalog.sha256(data), bytes=len(data))
        rows.append(row)
        payload['mods/' + path.name] = data
    payload[catalog.CATALOG] = (json.dumps({'schema': spec['schema'], 'mods': rows}, ensure_ascii=False, indent=2) + '\n').encode()
    checksums = {name: catalog.sha256(data) for name, data in sorted(payload.items())}
    payload[catalog.CHECKSUMS] = (json.dumps(checksums, indent=2) + '\n').encode()
    if any(len(payload[name]) > catalog.MAX_JSON for name in (catalog.CATALOG, catalog.CHECKSUMS)):
        raise ValueError('Catalog or checksum list too large')
    catalog.validate_payload(payload)

    stage_dir.mkdir(parents=True, exist_ok=True)
    stage = Path(tempfile.mkdtemp(prefix='mods-catalog-', dir=stage_dir))
    archive = stage / 'mods-catalog.tar.gz'
    with tarfile.open(archive, 'w:gz') as output:
        for name, data in sorted(payload.items()):
            path = stage / name
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_bytes(data)
            output.add(path, arcname=name)
    return stage, archive, checksums


def publish(stage, archive, checksums):
    options = ['-o', 'BatchMode=yes', '-o', 'ConnectTimeout=10']
    host = 'qiye-server'
    ssh = ['ssh', '-T', *options, host]

    def remote(command):
        return subprocess.run([*ssh, command], capture_output=True, text=True, check=True).stdout.strip()

    expected = remote('sha256sum /opt/tsl-hub-updates/current/SHA256SUMS').split()[0]
    if not catalog.DIGEST.fullmatch(expected):
        raise ValueError('Invalid remote SHA256SUMS digest')
    incoming = remote('mktemp -d /tmp/tsl-hub-mods.XXXXXX')
    if not re.fullmatch(r'/tmp/tsl-hub-mods\.[a-zA-Z0-9]+', incoming):
        raise ValueError('Unexpected remote staging path')
    subprocess.run(['scp', *options, str(archive), str(DEPLOY), host + ':' + incoming + '/'], check=True)
    receipt = remote(f'sudo -n python3 {incoming}/deploy-mod-catalog.py {incoming}/mods-catalog.tar.gz {expected}')
    (stage / 'deployment.json').write_text(receipt + '\n', encoding='utf-8')
    print(receipt, flush=True)
    public = stage / 'public'
    public.mkdir()
    for name, digest in checksums.items():
        path = public / Path(name).name
        size = (stage / name).stat().st_size
        subprocess.run(['curl', '-fsS', '--proto', '=https', '--connect-timeout', '10', '--max-time', '120',
                        '--max-filesize', str(size), '-H', 'Cache-Control: no-cache', '-o', str(path),
                        catalog.BASE_URL + path.name], check=True)
        if path.stat().st_size != size or catalog.file_sha256(path) != digest:
            raise ValueError(f'Public size/digest mismatch: {name}')
    (stage / 'public-verification.json').write_text(json.dumps(checksums, indent=2) + '\n', encoding='utf-8')
    print(f'Public catalog and {len(checksums) - 1} packages verified')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--config', type=Path, default=ROOT / 'mods-catalog-26.3.json')
    parser.add_argument('--source-dir', type=Path, default=SOURCE)
    parser.add_argument('--stage-dir', type=Path, default=ROOT / 'build/releases')
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument('--stage-only', action='store_true', help='stage offline (default)')
    mode.add_argument('--publish', action='store_true', help='explicitly upload and deploy to qiye-server')
    args = parser.parse_args()
    stage, archive, checksums = stage_catalog(args.config, args.source_dir, args.stage_dir)
    print(stage, flush=True)
    if args.publish:
        publish(stage, archive, checksums)


if __name__ == '__main__':
    main()
