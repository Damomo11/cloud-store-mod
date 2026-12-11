#!/usr/bin/env python3
"""Offline signed-region, route, projection, receipt and durable-progress regression."""
import gzip
import hashlib
import os
from pathlib import Path
from test_targets import compiled_target
import struct
import subprocess
import tempfile

root = Path(__file__).resolve().parent
target = os.environ.get('HUB_MC_TARGET', '26.3')
build = compiled_target(target)
cp = str(build/'classes') + ':' + (build/'classpath.txt').read_text()
java = Path.home()/'Library/Application Support/PrismLauncher/java/java-runtime-epsilon/bin'

def text(value):
    raw = value.encode()
    return struct.pack('>H', len(raw)) + raw

def tag(kind, name, payload):
    return bytes([kind]) + text(name) + payload

def xyz(x, y, z):
    return b''.join(tag(3, k, struct.pack('>i', n)) for k, n in zip('xyz', (x, y, z))) + bytes(1)

def fixture():
    width, height, length = 4, 8, 300
    words = [0] * ((width * height * length * 2 + 63) // 64)
    for x in range(width):
        for z in range(length):
            if (x, z) == (1, 255):
                continue
            y = 1 + min(z % 6, 6 - z % 6)
            for level, value in ((y, 1 if z % 3 else 3), (y + 1, 2)):
                bit = ((level * length + z) * width + x) * 2
                words[bit // 64] |= value << (bit % 64)
    states = b''.join(tag(8, 'Name', text('minecraft:' + n)) + bytes(1)
                      for n in ('air', 'stone', 'glass', 'diorite'))
    region = (tag(12, 'BlockStates', struct.pack('>i', len(words)) + b''.join(struct.pack('>Q', n) for n in words))
              + tag(9, 'BlockStatePalette', bytes([10]) + struct.pack('>i', 4) + states)
              + tag(10, 'Size', xyz(-4, 8, 300)) + tag(10, 'Position', xyz(3, 1, -5)) + bytes(1))
    return gzip.compress(tag(10, '', tag(10, 'Regions', tag(10, 'signed', region) + bytes(1)) + bytes(1)), mtime=0)

with tempfile.TemporaryDirectory() as tmp:
    directory = Path(tmp)
    raw = fixture()
    (directory/'fixture.litematic').write_bytes(raw)
    sources = sorted((root/'src/test/map-art').rglob('*.java'))
    subprocess.run([str(java/'javac'), '--release', '25', '-cp', cp, '-d', tmp,
                    str(root/'src/test/java/dev/cloudflight/GhastPlacementTest.java'),
                    str(root/'src/test/sim/dev/cloudflight/building/SimVanillaData.java'), *map(str,sources)], check=True)
    subprocess.run([str(java/'java'), '-Djava.awt.headless=true', '-cp', tmp + ':' + cp,
                    'dev.cloudflight.building.MapArtPipelineTest', tmp, hashlib.sha256(raw).hexdigest()], check=True)

    # Optional comparison using the independently verified source export from the map review.
    if 'ELLIE_HEIGHTFIELD_DIR' in os.environ:
        import ast
        import json
        import zipfile
        source_dir = Path(os.environ['ELLIE_HEIGHTFIELD_DIR'])
        palette = json.loads((source_dir/'analysis.json').read_text())['palette']
        palette_nbt = b''.join(tag(8, 'Name', text(e['Name'])) +
            (tag(10, 'Properties', b''.join(tag(8, key, text(val)) for key, val in e['Properties'].items()) + bytes(1)) if e.get('Properties') else b'') +
            bytes(1) for e in palette)
        arrays = {}
        with zipfile.ZipFile(source_dir/'heightfield.npz') as archive:
            for key, fmt, dtype in [('height', 'h', '<i2'), ('state', 'B', '|u1')]:
                blob = archive.read(key+'.npy')
                assert blob[:8] == b'\x93NUMPY\x01\x00'
                head = 10 + int.from_bytes(blob[8:10], 'little')
                metadata = ast.literal_eval(blob[10:head].decode().strip())
                assert metadata['descr'] == dtype and not metadata['fortran_order'] and metadata['shape'] == (2306,4098)
                arrays[key] = memoryview(blob)[head:].cast(fmt)
        args = []
        for x0,z0,width,length in [(2048,1024,1,256),(2048,1024,4,128),(3260,781,2,32)]:
            cells = [(x,z,arrays['height'][(z+z0)*4098+x+x0],arrays['state'][(z+z0)*4098+x+x0])
                     for x in range(width) for z in range(length)]
            lo = min(y for _,_,y,_ in cells)
            height = max(y for _,_,y,_ in cells) - lo + 2
            bits = (len(palette)-1).bit_length()
            words = [0]*((width*length*height*bits+63)//64)
            for x,z,y,color in cells:
                assert color
                for at,value in [(y-lo,color),(y-lo+1,2)]:
                    bit = ((at*length+z)*width+x)*bits
                    words[bit//64] |= value << (bit%64) & ((1<<64)-1)
                    if bit%64+bits>64: words[bit//64+1] |= value >> (64-bit%64)
            region = (tag(10, 'Size', xyz(width,height,length)) + tag(10, 'Position', xyz(0,0,0)) +
                      tag(9, 'BlockStatePalette', bytes([10])+struct.pack('>i',len(palette))+palette_nbt) +
                      tag(12, 'BlockStates', struct.pack('>i',len(words))+b''.join(struct.pack('>Q',n) for n in words))+bytes(1))
            raw = gzip.compress(tag(10,'',tag(10,'Regions',tag(10,'sample',region)+bytes(1))+bytes(1)),mtime=0)
            sample = directory/f'X{x0}-Z{z0}-{width}x{length}.litematic'
            sample.write_bytes(raw)
            args.extend([str(sample),hashlib.sha256(raw).hexdigest()])
        subprocess.run([str(java/'java'), '-Djava.awt.headless=true', '-cp', tmp+':'+cp,
                        'dev.cloudflight.building.MapArtRouteReplay', *args],check=True)
