#!/usr/bin/env python3
"""Generate an HTTPS update manifest from an already built Muyu Hub jar."""
import argparse
import hashlib
import json
from pathlib import Path
from urllib.parse import urlparse
import zipfile

parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument('--jar', required=True, type=Path)
parser.add_argument('--url', required=True, help='Direct HTTPS download URL with no redirect')
parser.add_argument('--notes', required=True, type=Path, help='UTF-8 release notes')
parser.add_argument('--output', required=True, type=Path)
parser.add_argument('--history', type=Path, help='UTF-8 JSON array of release notes, newest first')
parser.add_argument('--history-url', help='Complete history archive on the same HTTPS update origin')
args = parser.parse_args()
url = urlparse(args.url)
if url.scheme != 'https' or not url.hostname or url.username or url.password or url.fragment:
    parser.error('Use a direct HTTPS URL')
if not 0 < args.jar.stat().st_size <= 64 * 1024 * 1024:
    parser.error('The update jar must be at most 64 MiB')
with zipfile.ZipFile(args.jar) as jar:
    meta = json.loads(jar.read('fabric.mod.json'))
game = meta.get('depends', {}).get('minecraft')
supported=list(json.loads((Path(__file__).parent / 'build-targets/universal.json').read_text())['targets'])
if meta.get('id') != 'flight_console' or not (game in ('26.1.2','26.3') if isinstance(game,str) else game == supported):
    parser.error('The jar must be TSL Hub with an explicit supported game matrix or a legacy migration target')
with args.jar.open('rb') as binary:
    digest = hashlib.file_digest(binary, 'sha256').hexdigest()
manifest = {
    'modId': meta['id'], 'minecraft': game, 'version': meta['version'],
    'url': args.url, 'sha256': digest,
    'bytes': args.jar.stat().st_size, 'notes': args.notes.read_text(encoding='utf-8')
}
if args.history:
    history = json.loads(args.history.read_text(encoding='utf-8'))
    if not isinstance(history, list) or len(history) > 64:
        parser.error('History must be an array of at most 64 releases')
    manifest['history'] = history
if args.history_url:
    archive = urlparse(args.history_url)
    if archive.scheme != 'https' or (archive.hostname,archive.port) != (url.hostname,url.port) or archive.username or archive.password or archive.fragment:
        parser.error('Complete history must use the same HTTPS update origin')
    manifest['historyUrl'] = args.history_url
payload = json.dumps(manifest, ensure_ascii=False, indent=2) + '\n'
if len(payload.encode('utf-8')) > 64000:
    parser.error('Release notes make the manifest too large')
args.output.parent.mkdir(parents=True, exist_ok=True)
with args.output.open('x', encoding='utf-8') as output:
    output.write(payload)
print(args.output)
