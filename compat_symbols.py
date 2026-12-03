"""Read versioned compile-time API shapes without initializing Minecraft classes."""
from pathlib import Path
import struct
import zipfile


class Reader:
    def __init__(self, data):
        self.data, self.pos = data, 0
    def take(self, n):
        result = self.data[self.pos:self.pos+n]; self.pos += n; return result
    def u1(self): return self.take(1)[0]
    def u2(self): return struct.unpack('>H', self.take(2))[0]
    def u4(self): return struct.unpack('>I', self.take(4))[0]


def members(data):
    r = Reader(data)
    if r.u4() != 0xCAFEBABE: raise ValueError('Not a Java class')
    r.take(4)
    count = r.u2(); pool = [None] * count; i = 1
    while i < count:
        tag = r.u1()
        if tag == 1: pool[i] = r.take(r.u2()).decode('utf-8', errors='replace')
        elif tag in (3,4): pool[i] = r.take(4)
        elif tag in (5,6): r.take(8); i += 1
        elif tag in (7,8,16,19,20): pool[i] = r.u2()
        elif tag in (9,10,11,12,17,18): r.take(4)
        elif tag == 15: r.take(3)
        else: raise ValueError('Unknown constant-pool entry '+str(tag))
        i += 1
    r.u2(); r.u2(); parent = r.u2(); superclass = pool[pool[parent]] if parent else None
    interfaces = [pool[pool[r.u2()]] for _ in range(r.u2())]
    result = {'fields': [], 'methods': [], 'super': superclass, 'interfaces': interfaces}
    for kind in ('fields','methods'):
        for _ in range(r.u2()):
            access, name, descriptor = r.u2(), pool[r.u2()], pool[r.u2()]
            result[kind].append((name,descriptor,access))
            for _ in range(r.u2()): r.u2(); r.take(r.u4())
    return result


class Symbols:
    def __init__(self, classpath):
        self.paths = [Path(x) for x in classpath.split(':')]
        self.archives, self.cache = {}, {}
    def get(self, name):
        key = name.replace('.','/')
        if key not in self.cache:
            self.cache[key] = None
            for path in self.paths:
                if path.is_dir():
                    file = path / (key+'.class')
                    if file.is_file(): self.cache[key] = members(file.read_bytes()); break
                elif path.suffix == '.jar' and path.is_file():
                    if path not in self.archives: self.archives[path] = zipfile.ZipFile(path)
                    z = self.archives[path]
                    try: data = z.read(key+'.class')
                    except KeyError: continue
                    self.cache[key] = members(data); break
        return self.cache[key]
    def has(self, name): return self.get(name) is not None
    def method(self, owner, name):
        symbol = self.get(owner)
        if not symbol: return None
        found = next((x for x in symbol['methods'] if x[0] == name),None)
        if found: return found
        for parent in ([symbol['super']] if symbol['super'] else []) + symbol['interfaces']:
            found = self.method(parent,name)
            if found: return found
        return None
