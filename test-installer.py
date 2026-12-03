from pathlib import Path
import json
import tempfile
import zipfile
from installer import install

root = Path(tempfile.mkdtemp(prefix='muyu-install-test-'))
mods = root / 'mods'
mods.mkdir()

def release(path, body):
    with zipfile.ZipFile(path, 'w') as archive:
        archive.writestr('fabric.mod.json', json.dumps({'id': 'flight_console'}))
        archive.writestr('LandingGuide.class', body)

source = root / 'muyu-hub.jar'
installed = mods / source.name
release(installed, b'old class')
release(source, b'updated landing class with a different compressed offset')
with zipfile.ZipFile(installed) as open_jvm_jar:
    install(source, mods, root / 'backups')
    assert open_jvm_jar.read('LandingGuide.class') == b'old class'
    assert open_jvm_jar.testzip() is None
with zipfile.ZipFile(installed) as current:
    assert current.read('LandingGuide.class') != b'old class'
release(mods / 'flight-console-old.jar', b'previous version')
install(source, mods, root / 'backups')
assert not (mods / 'flight-console-old.jar').exists()
assert len(list((root / 'backups').glob('*.jar'))) == 3
print('Passed: updating preserves an open JVM JAR, installs new bytes and retires duplicate mod versions')
