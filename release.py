#!/usr/bin/env python3
"""Build, validate and atomically publish TSL Hub to the owner's HTTPS update server."""
from pathlib import Path
import subprocess,sys

subprocess.run([sys.executable,str(Path(__file__).resolve().with_name('release-server.py')),*sys.argv[1:]],check=True)
