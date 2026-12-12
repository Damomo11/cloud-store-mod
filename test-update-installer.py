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


for mode in ('normal', 'staged-tampered', 'installed-changed', 'pending-replaced', 'replacement-incomplete', 'beta-on', 'beta-off', 'cancelled'):
    with tempfile.TemporaryDirectory(prefix='hub-updater-fixture-') as folder:
        sandbox = Path(folder)
        mods = sandbox / 'mods'
        updates = sandbox / 'updates'
        mods.mkdir()
        updates.mkdir()
        old = b'original fixture jar'
        new = b'updated fixture jar'
        expected = new
        succeeds = mode not in ('staged-tampered', 'installed-changed')
        target = mods / 'fixture.jar'
        source = updates / 'staged.jar'
        target.write_bytes(old if mode != 'installed-changed' else b'another installed release')
        source.write_bytes(new if mode != 'staged-tampered' else b'tampered download')
        plan = updates / 'pending.properties'
        plan.write_text(f'source={source}\ntarget={target}\nsha256={digest(new)}\npreviousSha256={digest(old)}\n')
        if mode.startswith('beta-'):
            plan.write_text(plan.read_text()+'version=0.10.102-beta.1\n')
            (updates/'beta.enabled').write_text('true\n')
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
            if mode == 'beta-off':
                (updates/'beta.enabled').unlink()
            elif mode == 'cancelled':
                plan.unlink()
            elif mode == 'pending-replaced':
                expected = b'newer verified update replaces earlier prepared release'
                replacement = updates / 'newer.jar'
                replacement.write_bytes(expected)
                temporary_plan = updates / 'pending-next.properties'
                temporary_plan.write_text(f'source={replacement}\ntarget={target}\nsha256={digest(expected)}\npreviousSha256={digest(old)}\n')
                temporary_plan.replace(plan)
            elif mode == 'replacement-incomplete':
                (updates / 'download-next.tmp').write_bytes(b'incomplete download')
            parent.kill()  # No client stopping hook or Java shutdown hook can run.
            parent.wait(timeout=5)
            if mode in ('cancelled','beta-off'):
                deadline=time.monotonic()+5
                while time.monotonic()<deadline:
                    try:os.kill(helper,0)
                    except ProcessLookupError:break
                    time.sleep(.05)
                else:raise AssertionError('installer did not exit after cancellation')
                assert target.read_bytes()==old and not (updates/'install-error.txt').exists()
                print('Passed Java update installer:', mode)
                continue
            deadline = time.monotonic() + 8
            while time.monotonic() < deadline:
                if succeeds and target.read_bytes() == expected:
                    break
                if not succeeds and (updates / 'install-error.txt').exists():
                    break
                time.sleep(.02)
            if succeeds:
                assert target.read_bytes() == expected, 'Installer must read the final committed plan after a forced parent exit'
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
