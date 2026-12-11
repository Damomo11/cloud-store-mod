#!/usr/bin/env python3
"""Validate a mod catalog archive and atomically publish it alongside TSL Hub."""
import argparse
import fcntl
import hashlib
import io
import json
import os
import re
import shutil
import tarfile
import tempfile
import zipfile
from pathlib import Path

ROOT = Path('/opt/tsl-hub-updates')
BASE_URL = 'https://101.42.109.219/tsl-hub/mods/'
MAX_JAR = 64 * 1024 * 1024
MAX_JSON = 256 * 1024
MAX_MODS = 128
CATALOG = 'mods/catalog.json'
CHECKSUMS = 'release-checksums.json'
MOD_ID = re.compile(r'[a-z][a-z0-9_-]{1,63}')
VERSION = re.compile(r'[A-Za-z0-9][A-Za-z0-9.+_-]{0,95}')
DIGEST = re.compile(r'[a-f0-9]{64}')
JAR = re.compile(r'[A-Za-z0-9][A-Za-z0-9.+_-]{0,159}\.jar')
DEVICES = re.compile(r'(?:con|prn|aux|nul|com[0-9]|lpt[0-9])', re.IGNORECASE)


def sha256(data):
    return hashlib.sha256(data).hexdigest()


def file_sha256(path):
    digest = hashlib.sha256()
    with path.open('rb') as content:
        for chunk in iter(lambda: content.read(1024 * 1024), b''):
            digest.update(chunk)
    return digest.hexdigest()


def jar_name(name):
    return (isinstance(name, str) and JAR.fullmatch(name)
            and not DEVICES.fullmatch(name.split('.')[0]))


def matches(pattern, text):
    return isinstance(text, str) and pattern.fullmatch(text)


def string_list(values, pattern):
    return (isinstance(values, list) and all(matches(pattern, value) for value in values)
            and len(values) == len(set(values)))


def jar_entry(jar, name, maximum):
    entries = [entry for entry in jar.infolist() if entry.filename == name]
    if len(entries) != 1 or entries[0].is_dir() or entries[0].file_size > maximum:
        raise ValueError(f'Missing, duplicate or oversized JAR entry: {name}')
    with jar.open(entries[0]) as content:
        data = content.read(maximum + 1)
    if len(data) > maximum:
        raise ValueError(f'Oversized JAR entry: {name}')
    return data


def validate_jar(data, row):
    package_id = row.get('packageId', row['id'])
    version = row['version']
    logical_versions = []
    remaining = 2 * MAX_JAR
    visited = 0

    def visit(jar_bytes, depth):
        nonlocal remaining, visited
        visited += 1
        if depth > 4 or visited > 64:
            raise ValueError('Too many nested JARs')
        with zipfile.ZipFile(io.BytesIO(jar_bytes)) as jar:
            meta = json.loads(jar_entry(jar, 'fabric.mod.json', MAX_JSON))
            if not isinstance(meta, dict) or not matches(MOD_ID, meta.get('id')) or not isinstance(meta.get('version'), str):
                raise ValueError('Invalid fabric.mod.json')
            if depth == 0 and (meta['id'], meta['version']) != (package_id, version):
                raise ValueError(f'Package ID/version mismatch for {row["id"]}')
            if meta['id'] == row['id']:
                logical_versions.append(meta['version'])
            children = meta.get('jars', [])
            if not isinstance(children, list):
                raise ValueError('Invalid Fabric nested JAR declarations')
            for child in children:
                name = child.get('file') if isinstance(child, dict) else None
                if (not isinstance(name, str) or not name.endswith('.jar') or '\\' in name
                        or any(part in ('', '.', '..') for part in name.split('/'))):
                    raise ValueError('Unsafe nested JAR path')
                nested = jar_entry(jar, name, min(remaining, MAX_JAR))
                remaining -= len(nested)
                visit(nested, depth + 1)

    visit(data, 0)
    if logical_versions != [version]:
        raise ValueError(f'Logical mod ID/version mismatch for {row["id"]}')


def validate_payload(payload):
    checksums = json.loads(payload[CHECKSUMS])
    if not isinstance(checksums, dict) or set(checksums) != payload.keys() - {CHECKSUMS}:
        raise ValueError('Incomplete release checksums')
    for name, digest in checksums.items():
        if sha256(payload[name]) != digest:
            raise ValueError(f'Release digest mismatch: {name}')
    catalog = json.loads(payload[CATALOG])
    rows = catalog['mods']
    if type(catalog.get('schema')) is not int or catalog['schema'] != 1 or not isinstance(rows, list) or not 1 <= len(rows) <= MAX_MODS:
        raise ValueError('Invalid catalog schema or size')
    files = set()
    games = {}
    for row in rows:
        mod_id, version, name = row['id'], row['version'], row['fileName']
        if not (matches(MOD_ID, mod_id) and matches(MOD_ID, row.get('packageId', mod_id)) and matches(VERSION, version)
                and jar_name(name) and name.lower() not in files and row['url'] == BASE_URL + name
                and row['category'] in ('building', 'core', 'recommended')
                and all(isinstance(row[key], str) and row[key].strip() and len(row[key]) <= 240 for key in ('name', 'summary'))
                and string_list(row['requires'], MOD_ID) and string_list(row['minecraft'], VERSION) and row['minecraft']):
            raise ValueError(f'Invalid or duplicate catalog entry: {mod_id}')
        entry = 'mods/' + name
        data = payload[entry]
        if (type(row['bytes']) is not int or not 0 < row['bytes'] <= MAX_JAR or row['bytes'] != len(data)
                or row['sha256'] != checksums[entry]):
            raise ValueError(f'Catalog size/digest mismatch: {name}')
        for game in row['minecraft']:
            mods = games.setdefault(game, {})
            if mod_id in mods:
                raise ValueError(f'Duplicate {mod_id} for Minecraft {game}')
            mods[mod_id] = row['requires']
        validate_jar(data, row)
        files.add(name.lower())
    if set(checksums) != {CATALOG, *('mods/' + row['fileName'] for row in rows)}:
        raise ValueError('Unexpected catalog files')
    for game, mods in games.items():
        checked = set()

        def check_dependencies(mod_id, visiting):
            if mod_id not in mods or mod_id in visiting:
                raise ValueError(f'Missing or cyclic dependency: {mod_id} on Minecraft {game}')
            if mod_id not in checked:
                for dependency in mods[mod_id]:
                    check_dependencies(dependency, visiting | {mod_id})
                checked.add(mod_id)

        for mod_id in mods:
            check_dependencies(mod_id, set())
    return catalog


def read_archive(path):
    payload = {}
    total = 0
    with tarfile.open(path, 'r|gz') as archive:
        for member in archive:
            name = member.name
            metadata = name in (CATALOG, CHECKSUMS)
            if (not member.isfile() or not 0 < member.size <= (MAX_JSON if metadata else MAX_JAR)
                    or (not metadata and not (name.startswith('mods/') and jar_name(name[5:])))
                    or name in payload or len(payload) >= MAX_MODS + 2):
                raise ValueError(f'Unexpected archive member: {name}')
            total += member.size
            if total > 4 * MAX_JAR:
                raise ValueError('Catalog archive too large')
            with archive.extractfile(member) as content:
                payload[name] = content.read()
    return payload


def snapshot_checksums(snapshot):
    sums = {}
    for path in sorted(snapshot.rglob('*')):
        if path.is_symlink() or not (path.is_file() or path.is_dir()):
            raise ValueError(f'Unexpected snapshot path: {path}')
        if path.is_file() and path != snapshot / 'SHA256SUMS':
            name = path.relative_to(snapshot).as_posix()
            if '\\' in name or any(character in name for character in ('\r', '\n')):
                raise ValueError(f'Invalid snapshot filename: {name!r}')
            sums[name] = file_sha256(path)
    return sums


def checksum_text(sums):
    return ''.join(f'{sums[name]}  {name}\n' for name in sorted(sums))


def deploy(root, archive, expected):
    payload = read_archive(archive)
    catalog = validate_payload(payload)
    root = root.resolve(strict=True)
    with (root / '.publish.lock').open('a') as lock:
        fcntl.flock(lock, fcntl.LOCK_EX)
        current = root / 'current'
        releases = root / 'releases'
        previous = current.resolve(strict=True)
        if not current.is_symlink() or releases.is_symlink() or previous.parent != releases:
            raise ValueError('Unexpected current release location')
        checksum_path = previous / 'SHA256SUMS'
        if not checksum_path.is_file() or checksum_path.is_symlink() or file_sha256(checksum_path) != expected:
            raise ValueError('Cloud changed during preparation; left unchanged')
        before = snapshot_checksums(previous)
        published_sums = {}
        for line in checksum_path.read_text(encoding='utf-8').splitlines():
            digest, separator, name = line.partition('  ')
            if not separator or not DIGEST.fullmatch(digest) or name in published_sums:
                raise ValueError('Invalid current SHA256SUMS')
            published_sums[name] = digest
        if before != published_sums:
            raise ValueError('Current snapshot does not match SHA256SUMS')
        release = Path(tempfile.mkdtemp(prefix='mods-', dir=releases))
        link = root / ('.current-' + release.name)
        switched = False

        def clone(source, destination):
            return os.link(source, destination) if Path(source).suffix == '.jar' else shutil.copy2(source, destination)

        try:
            shutil.copytree(previous, release, copy_function=clone, dirs_exist_ok=True)
            for name, data in payload.items():
                if name == CHECKSUMS:
                    continue
                target = release / name
                if target.suffix == '.jar' and target.exists():
                    if file_sha256(target) != sha256(data):
                        raise ValueError(f'Published binaries are immutable: {name}')
                    continue
                target.parent.mkdir(parents=True, exist_ok=True)
                target.write_bytes(data)
                target.chmod(0o644)
            after = snapshot_checksums(release)
            if any(after.get(name) != digest for name, digest in before.items() if name != CATALOG):
                raise ValueError('Prior snapshot files changed')
            if any(after.get(name) != sha256(data) for name, data in payload.items() if name != CHECKSUMS):
                raise ValueError('Staged snapshot failed verification')
            (release / 'SHA256SUMS').write_text(checksum_text(after), encoding='utf-8')
            link.symlink_to(release)
            if current.resolve(strict=True) != previous or file_sha256(checksum_path) != expected:
                raise ValueError('Cloud changed during preparation; left unchanged')
            os.replace(link, current)
            switched = True
        finally:
            link.unlink(missing_ok=True)
            if not switched:
                shutil.rmtree(release)
    return {'previous': str(previous), 'current': str(release), 'mods': len(catalog['mods'])}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('archive', type=Path)
    parser.add_argument('expected_sha256', help='digest of the live SHA256SUMS before staging')
    parser.add_argument('--root', type=Path, default=ROOT, help='use a temporary snapshot root for offline tests')
    args = parser.parse_args()
    print(json.dumps(deploy(args.root, args.archive, args.expected_sha256)))


if __name__ == '__main__':
    main()
