#!/usr/bin/env python3
"""Install this independent archive only; never reload the game or warehouse bot."""
import datetime as dt
import hashlib
import json
import os
from pathlib import Path
import pwd
import shutil
import subprocess
import sys
import tempfile
import time
import urllib.request


def run(*args):
    return subprocess.run(args, check=True, capture_output=True, text=True).stdout


def main():
    if os.geteuid() != 0:
        raise RuntimeError("Run with sudo after uploading and checking the complete candidate")
    candidate = Path(sys.argv[1]).resolve()
    expected_caddy = sys.argv[2]
    manifest = json.loads((candidate / "manifest.json").read_text())
    for name, sha in manifest.items():
        if Path(name).name != name or hashlib.sha256((candidate / name).read_bytes()).hexdigest() != sha:
            raise RuntimeError("Candidate file checksum mismatch")
    required = {"build_records.py", "backup_records.py", "tsl-build-records.service", "tsl-build-records-backup.service", "tsl-build-records-backup.timer"}
    if not required.issubset(manifest):
        raise RuntimeError("Incomplete server candidate")
    caddy = Path("/etc/caddy/Caddyfile")
    original = caddy.read_bytes()
    if hashlib.sha256(original).hexdigest() != expected_caddy:
        raise RuntimeError("Caddy changed; preserve it and inspect before deploying")
    timestamp = dt.datetime.now(dt.timezone.utc).strftime("%Y%m%dT%H%M%SZ")
    backup = Path("/var/backups/tsl-build-records-deploy") / timestamp
    backup.mkdir(parents=True, mode=0o700)
    (backup / "Caddyfile").write_bytes(original)
    units = ["tsl-build-records.service", "tsl-build-records-backup.service", "tsl-build-records-backup.timer"]
    for unit in units:
        source = Path("/etc/systemd/system") / unit
        if source.exists():
            if "/opt/tsl-build-records/" not in source.read_text() and not unit.endswith(".timer"):
                raise RuntimeError("Existing unrelated service preserved")
            shutil.copy2(source, backup / unit)
    try:
        account = pwd.getpwnam("tsl-build-records")
    except KeyError:
        run("useradd", "--system", "--home-dir", "/var/lib/tsl-build-records", "--shell", "/usr/sbin/nologin", "tsl-build-records")
        account = pwd.getpwnam("tsl-build-records")
    for directory in (Path("/var/lib/tsl-build-records"), Path("/var/backups/tsl-build-records")):
        directory.mkdir(mode=0o700, exist_ok=True)
        os.chown(directory, account.pw_uid, account.pw_gid)
    root = Path("/opt/tsl-build-records")
    release = root / "releases" / (timestamp + "-" + manifest["build_records.py"][:12])
    release.mkdir(parents=True)
    for name in required:
        shutil.copy2(candidate / name, release / name)
        os.chmod(release / name, 0o644)
    current = root / "current"
    previous = os.readlink(current) if current.is_symlink() else None
    if current.exists() and not current.is_symlink():
        raise RuntimeError("Current application path is not a managed symlink")
    temporary = root / "current-next"
    temporary.symlink_to(release)
    os.replace(temporary, current)
    caddy_changed = False
    try:
        for unit in units:
            shutil.copy2(release / unit, Path("/etc/systemd/system") / unit)
        run("systemctl", "daemon-reload")
        run("systemctl", "enable", "tsl-build-records.service")
        run("systemctl", "restart", "tsl-build-records.service")
        for attempt in range(20):
            try:
                with urllib.request.urlopen("http://127.0.0.1:18026/health", timeout=2) as response:
                    if json.load(response).get("service") == "tsl-build-records":
                        break
            except OSError:
                time.sleep(0.5)
        else:
            raise RuntimeError("Archive failed its local health check")
        marker = "\t\t# BEGIN TSL HUB WAREHOUSE BRIDGE\n"
        text = original.decode()
        start, end = "\t\t# BEGIN TSL BUILD RECORDS\n", "\t\t# END TSL BUILD RECORDS\n"
        route = start + "\t\thandle_path /tsl-hub/records/* {\n\t\t\treverse_proxy 127.0.0.1:18026\n\t\t}\n" + end
        if start in text:
            begin = text.index(start)
            stop = text.index(end, begin) + len(end)
            text = text[:begin] + route + text[stop:]
        else:
            if text.count(marker) != 1:
                raise RuntimeError("Expected existing route anchor not found")
            text = text.replace(marker, route + marker)
        if text.encode() != original:
            with tempfile.NamedTemporaryFile(dir=caddy.parent, suffix=".caddy", delete=False) as file:
                config = Path(file.name)
                file.write(text.encode())
            try:
                run("caddy", "validate", "--config", str(config), "--adapter", "caddyfile")
                os.chmod(config, 0o644)
                os.replace(config, caddy)
                caddy_changed = True
                run("systemctl", "reload", "caddy")
            finally:
                config.unlink(missing_ok=True)
        run("systemctl", "enable", "--now", "tsl-build-records-backup.timer")
        run("systemctl", "start", "tsl-build-records-backup.service")
    except BaseException:
        if caddy_changed:
            caddy.write_bytes(original)
            run("systemctl", "reload", "caddy")
        if previous:
            temporary.symlink_to(previous)
            os.replace(temporary, current)
        for unit in units:
            target = Path("/etc/systemd/system") / unit
            if (backup / unit).exists():
                shutil.copy2(backup / unit, target)
            else:
                subprocess.run(["systemctl", "disable", "--now", unit], capture_output=True)
                target.unlink(missing_ok=True)
        run("systemctl", "daemon-reload")
        if previous:
            run("systemctl", "restart", "tsl-build-records.service")
        raise
    result = {"at": timestamp, "release": str(release), "backup": str(backup), "sourceSha256": manifest["build_records.py"],
              "health": "http://127.0.0.1:18026/health", "gameRestarted": False, "warehouseBotRestarted": False}
    (root / "deployment.json").write_text(json.dumps(result, indent=2) + "\n")
    print(json.dumps(result))


if __name__ == "__main__":
    main()
