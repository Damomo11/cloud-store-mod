#!/usr/bin/env python3
"""Consistent daily SQLite snapshots; archive events themselves are never expired."""
import argparse
import datetime as dt
import gzip
import os
from pathlib import Path
import shutil
import sqlite3
import tempfile
from zoneinfo import ZoneInfo


def backup(database, directory):
    directory = Path(directory)
    directory.mkdir(parents=True, exist_ok=True)
    date = dt.datetime.now(ZoneInfo("Asia/Shanghai")).date()
    target = directory / f"records-{date}.sqlite3.gz"
    with tempfile.TemporaryDirectory(prefix="records-backup-", dir=directory) as temporary:
        snapshot = Path(temporary) / "snapshot.sqlite3"
        with sqlite3.connect(f"file:{Path(database).resolve()}?mode=ro", uri=True) as source, sqlite3.connect(snapshot) as destination:
            size = source.execute("PRAGMA page_count").fetchone()[0] * source.execute("PRAGMA page_size").fetchone()[0]
            if shutil.disk_usage(directory).free < size * 2 + 512 * 1024**2:
                raise RuntimeError("备份空间不足，保留现有数据库和快照")
            source.backup(destination)
            if destination.execute("PRAGMA integrity_check").fetchone()[0] != "ok":
                raise RuntimeError("施工档案快照完整性检查失败")
        zipped = Path(temporary) / "snapshot.gz"
        with snapshot.open("rb") as source, gzip.open(zipped, "wb") as output:
            shutil.copyfileobj(source, output)
        os.chmod(zipped, 0o600)
        os.replace(zipped, target)
    # Keep seven daily and eight weeks of Sunday snapshots. No raw records are deleted.
    for path in directory.glob("records-????-??-??.sqlite3.gz"):
        old = dt.date.fromisoformat(path.name[8:18])
        age = (date - old).days
        if age > 56 or age > 7 and old.weekday() != 6:
            path.unlink()
    return target


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--database", default="/var/lib/tsl-build-records/records.sqlite3")
    parser.add_argument("--directory", default="/var/backups/tsl-build-records")
    args = parser.parse_args()
    print(backup(args.database, args.directory))
