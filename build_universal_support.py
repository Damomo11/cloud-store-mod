"""Read-only build constants shared with validation, without executing the build CLI."""
import importlib.util
import json
from pathlib import Path
_spec=importlib.util.spec_from_file_location('hub_universal_build',Path(__file__).with_name('build-universal.py'))
_module=importlib.util.module_from_spec(_spec);_spec.loader.exec_module(_module)
ROOT,WORK,TARGETS,JAVA,CONFIG=(_module.ROOT,_module.WORK,_module.TARGETS,_module.JAVA,_module.CONFIG)
OPTIONAL_TARGETS=[game for game in TARGETS if game.startswith('26.')]

def check_printer_receipt(row, requested):
    installed=row.get('printerInstalled')
    expected=requested and row['minecraft'] in ('26.1','26.1.1','26.1.2','26.3')
    if row.get('printerRequested') is not requested or installed is not expected or row.get('printer') is not installed:
        raise ValueError(f'Unexpected Fabric printer coverage: {row} (requested={requested}, expected installed={expected})')

def checked_fabric_results(requested, sha256):
    report=json.loads((WORK/('test-printer-receipt.json' if requested else 'test-receipt.json')).read_text())
    rows=report['results']
    if report['sha256']!=sha256 or [row['minecraft'] for row in rows]!=(OPTIONAL_TARGETS if requested else TARGETS) or not all(row.get('passed') is True for row in rows):
        raise ValueError('Incomplete Fabric checks or wrong artifact digest')
    for row in rows:check_printer_receipt(row,requested)
    return rows
