"""Install our mod by replacing directory entries, never truncating a JVM's open JAR."""
from pathlib import Path
import os
import shutil
import tempfile
import time
import zipfile
import json


def install(source: Path, mods: Path, backups: Path) -> Path:
    with zipfile.ZipFile(source) as archive:
        metadata = json.loads(archive.read('fabric.mod.json'))
        if metadata['id'] != 'flight_console' or archive.testzip() is not None:
            raise ValueError('Unexpected or corrupt Muyu Hub release')
    destination = mods / source.name
    backups.mkdir(parents=True, exist_ok=True)
    previous = []
    for path in mods.glob('*.jar'):
        try:
            with zipfile.ZipFile(path) as archive:
                if json.loads(archive.read('fabric.mod.json')).get('id') == metadata['id']:
                    previous.append(path)
        except (zipfile.BadZipFile, KeyError, json.JSONDecodeError):
            if path.name.startswith(('flight-console-', 'muyu-hub-')):
                raise ValueError('Existing Muyu Hub JAR is invalid; original file kept')
    for path in previous:
        shutil.copy2(path, backups / (str(time.time_ns()) + '-' + path.name))
    handle, temporary = tempfile.mkstemp(prefix='.muyu-hub-', suffix='.tmp', dir=mods)
    os.close(handle)
    try:
        shutil.copy2(source, temporary)
        os.replace(temporary, destination)
        for path in previous:
            if path != destination:
                path.unlink()
    finally:
        Path(temporary).unlink(missing_ok=True)
    return destination
