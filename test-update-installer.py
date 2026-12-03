#!/usr/bin/env python3
"""Test the actual Java updater against sandbox files and disposable JVMs only."""
from pathlib import Path
import hashlib
import os
import signal
import subprocess
import tempfile
import time

root = Path(__file__).resolve().parent
java = Path.home() / 'Library/Application Support/PrismLauncher/java/java-runtime-epsilon/bin'
classes = root / 'build/update-test-classes'
classes.mkdir(parents=True, exist_ok=True)
subprocess.run([str(java / 'javac'), '--release', '25', '-d', str(classes),
                str(root / 'src/main/java/dev/cloudflight/HubUpdateInstaller.java'),
                str(root / 'src/test/java/dev/cloudflight/UpdateInstallerLauncher.java')], check=True)


def digest(data):
    return hashlib.sha256(data).hexdigest()


for mode in ('normal', 'staged-tampered', 'installed-changed'):
    with tempfile.TemporaryDirectory(prefix='hub-updater-fixture-') as folder:
        sandbox = Path(folder)
        mods = sandbox / 'mods'
        updates = sandbox / 'updates'
        mods.mkdir()
        updates.mkdir()
        old = b'original fixture jar'
        new = b'updated fixture jar'
        target = mods / 'fixture.jar'
        source = updates / 'staged.jar'
        target.write_bytes(old if mode != 'installed-changed' else b'another installed release')
        source.write_bytes(new if mode != 'staged-tampered' else b'tampered download')
        plan = updates / 'pending.properties'
        plan.write_text(f'source={source}\ntarget={target}\nsha256={digest(new)}\npreviousSha256={digest(old)}\n')
        marker = sandbox / 'helper.pid'
        parent = subprocess.Popen([str(java / 'java'), '-cp', str(classes),
                                   'dev.cloudflight.UpdateInstallerLauncher', str(plan), str(marker)],
                                  stdout=subprocess.PIPE, stderr=subprocess.PIPE)
        helper = None
        try:
            deadline = time.monotonic() + 8
            while not marker.exists() and time.monotonic() < deadline:
                if parent.poll() is not None:
                    raise AssertionError(parent.communicate())
                time.sleep(.02)
            assert marker.exists(), 'Installer must be armed before client shutdown'
            helper = int(marker.read_text())
            time.sleep(.2)
            assert target.read_bytes() != new, 'A running client must keep its current JAR'
            parent.kill()  # No client stopping hook or Java shutdown hook can run.
            parent.wait(timeout=5)
            deadline = time.monotonic() + 8
            while time.monotonic() < deadline:
                if mode == 'normal' and target.read_bytes() == new:
                    break
                if mode != 'normal' and (updates / 'install-error.txt').exists():
                    break
                time.sleep(.02)
            if mode == 'normal':
                assert target.read_bytes() == new, 'Installer must survive a forced parent exit'
                assert any(p.read_bytes() == old for p in (updates / 'backups').iterdir()), 'Original JAR must be backed up'
            else:
                assert target.read_bytes() != new, 'Verification failure must preserve installed bytes'
                assert (updates / 'install-error.txt').is_file(), 'Failure must be visible'
            print('Passed Java update installer:', mode)
        finally:
            if parent.poll() is None:
                parent.kill()
                parent.wait(timeout=5)
            if helper is not None:
                try:
                    os.kill(helper, signal.SIGTERM)
                except ProcessLookupError:
                    pass
