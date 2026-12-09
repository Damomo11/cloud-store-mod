#!/usr/bin/env python3
"""Focused checks for old-order recovery and complete version history, without starting a game."""
import os
from pathlib import Path
import subprocess
import sys

root=Path(__file__).resolve().parent
for name in ('test-delivery.py','test-updater.py','test-update-history.py'):
    subprocess.run([sys.executable,str(root/name)],cwd=root,env={**os.environ,'HUB_MC_TARGET':'26.3'},check=True)
