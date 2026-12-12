#!/usr/bin/env python3
"""Test the real update controller with main-menu and metadata fixtures only."""
from pathlib import Path
from test_targets import compiled_target
import os
import subprocess
import tempfile
root = Path(__file__).resolve().parent
java = Path.home() / 'Library/Application Support/PrismLauncher/java/java-runtime-epsilon/bin'
target = os.environ.get('HUB_MC_TARGET', '26.3')
compiled = compiled_target(target)
classpath = str(compiled / 'classes') + ':' + (compiled / 'classpath.txt').read_text()
classes = root / 'build/updater-lifecycle-test' / target / 'classes'
classes.mkdir(parents=True, exist_ok=True)
sources = [root / 'src/main/java/dev/cloudflight' / name for name in ('HubUpdater.java', 'HubCloudApi.java', 'HubCloudSettings.java')]
sources += sorted((root / 'src/test/updater').rglob('*.java'))
sources += [root / 'src/test/login/dev/cloudflight/FlightClient.java']
subprocess.run([str(java / 'javac'), '--release', '25', '-encoding', 'UTF-8', '-cp', classpath, '-d', str(classes), *map(str, sources)], check=True)
with tempfile.TemporaryDirectory(prefix='hub-update-lifecycle-') as directory:
    # Use the actual signed loader, without the lifecycle stubs on this classpath.
    probe=Path(directory)/'ChannelOrder.java'
    probe.write_text('''import net.fabricmc.loader.api.Version;
class ChannelOrder {
    public static void main(String[] args) throws Exception {
        String[] versions={"0.10.99","0.10.100","0.10.101-beta.1","0.10.101-beta.10","0.10.101"};
        for(int i=1;i<versions.length;i++)
            if(Version.parse(versions[i-1]).compareTo(Version.parse(versions[i]))>=0)throw new AssertionError(versions[i]);
    }
}''')
    subprocess.run([str(java / 'java'),'-cp',classpath,str(probe)],check=True)
    subprocess.run([str(java / 'java'), '-cp', str(classes) + ':' + classpath, 'dev.cloudflight.UpdaterLifecycleTest', directory], check=True)
    subprocess.run([str(java / 'java'), '-cp', str(classes) + ':' + classpath, 'dev.cloudflight.UpdaterReplacementTest', str(Path(directory)/'replacement')], check=True)
