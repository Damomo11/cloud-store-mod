#!/usr/bin/env python3
"""Fetch pinned build-only dependencies over verified HTTPS; never install into a game instance."""
from concurrent.futures import ThreadPoolExecutor
import hashlib
from pathlib import Path
import shutil
import subprocess
import zipfile


def mixin_extras(jars, destination):
    """Compile against the same MixinExtras already provided by the pinned Fabric Loader."""
    loader = max((p for p in jars if p.name.startswith('fabric-loader-')), key=lambda p: p.name)
    with zipfile.ZipFile(loader) as archive:
        names = [n for n in archive.namelist() if n.startswith('META-INF/jars/mixinextras-fabric-') and n.endswith('.jar')]
        if len(names) != 1:
            raise RuntimeError('Fabric Loader must provide one MixinExtras library')
        output = destination / Path(names[0]).name
        output.write_bytes(archive.read(names[0]))
        return output


def prepare(root, prism, target):
    import json
    lock = json.loads((root / 'build-targets' / (target + '.json')).read_text())
    cache = root / 'build/compat-26.1.2/libraries'

    def artifact(item):
        relative = Path(item['path'])
        if relative.is_absolute() or '..' in relative.parts:
            raise ValueError('Unsafe dependency path')
        path = cache / relative
        algorithm = 'sha512' if 'sha512' in item else 'sha1'

        def valid(candidate):
            return (candidate.is_file() and candidate.stat().st_size == item['size']
                    and hashlib.new(algorithm, candidate.read_bytes()).hexdigest() == item[algorithm])

        if valid(path):
            return path
        path.parent.mkdir(parents=True, exist_ok=True)
        local = root / item['local'] if 'local' in item else prism / 'libraries' / relative
        if valid(local):
            shutil.copy2(local, path)
            return path
        if 'url' not in item or not item['url'].startswith('https://'):
            raise FileNotFoundError(f'Missing verified build dependency: {local}')
        temporary = path.with_suffix('.download')
        subprocess.run(['curl', '--fail', '--silent', '--show-error', '--location', '--proto', '=https',
                        '--proto-redir', '=https', '--connect-timeout', '10', '--max-time', '120', '--retry', '2',
                        '--output', str(temporary), item['url']], check=True)
        if not valid(temporary):
            temporary.unlink(missing_ok=True)
            raise ValueError(f'Dependency checksum mismatch: {relative}')
        temporary.replace(path)
        return path

    with ThreadPoolExecutor(max_workers=6) as pool:
        jars = list(pool.map(artifact, lock['downloads']))
    api = cache / lock['fabricApi']
    nested = root / 'build/deps' / target
    if nested.exists():
        shutil.rmtree(nested)
    nested.mkdir(parents=True)
    with zipfile.ZipFile(api) as archive:
        for name in archive.namelist():
            if name.startswith('META-INF/jars/') and name.endswith('.jar'):
                (nested / Path(name).name).write_bytes(archive.read(name))
    mixin_extras(jars, nested)
    return jars + sorted(nested.glob('*.jar'))
