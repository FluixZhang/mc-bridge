"""Check direct Forge class/member links in one NAMED bridge against published shim classpaths.

Usage: python3 named_api.py BRIDGE.jar LOW HIGH maven-metadata.xml CACHE
CACHE is a flat directory of official forge-<mc>-<version>-shim.jar archives
and the referenced universal, fmlcore, javafmllanguage, forgespi and eventbus
JARs. No network or execution of archive code. Not a Minecraft patch or behavior test.
"""
import argparse
from contextlib import ExitStack
from functools import lru_cache
from hashlib import sha256
from io import BytesIO
import json
from pathlib import Path
import re
from struct import unpack
import tomllib
from xml.etree import ElementTree
from zipfile import ZipFile

from declaration import forge_range


def classfile(data):
    """Minimal JVM constant pool and declared member table (JVMS §4)."""
    f = BytesIO(data)
    u1 = lambda: unpack('>B', f.read(1))[0]
    u2 = lambda: unpack('>H', f.read(2))[0]
    u4 = lambda: unpack('>I', f.read(4))[0]
    if u4() != 0xcafebabe:
        raise ValueError('Invalid class file')
    f.read(4)
    pool = [None] * u2()
    i = 1
    while i < len(pool):
        tag = u1()
        if tag == 1:
            pool[i] = f.read(u2()).decode('utf-8', errors='replace')
        elif tag in (3, 4):
            f.read(4)
        elif tag in (5, 6):
            f.read(8); i += 1
        elif tag in (7, 8, 16, 19, 20):
            pool[i] = (tag, u2())
        elif tag in (9, 10, 11, 12, 17, 18):
            pool[i] = (tag, u2(), u2())
        elif tag == 15:
            f.read(3)
        else:
            raise ValueError(f'Unknown constant pool tag {tag}')
        i += 1
    name = lambda i: pool[pool[i][1]]
    access, owner, base = u2(), name(u2()), u2()
    parents = ([name(base)] if base else []) + [name(u2()) for _ in range(u2())]
    members = {}
    for kind in ('field', 'method'):
        for _ in range(u2()):
            flags, key, desc = u2(), pool[u2()], pool[u2()]
            if flags & 1:  # only public declarations can satisfy these external links
                members[kind, key, desc] = bool(flags & 8)
            for _ in range(u2()):
                u2(); f.seek(u4(), 1)
    classes, links = set(), set()
    for entry in pool:
        if isinstance(entry, str):
            classes.update(re.findall(r'net/minecraftforge/[\w/$]+', entry))
        elif isinstance(entry, tuple) and entry[0] in (9, 10, 11):
            tag, cls, sig = entry
            if name(cls).startswith('net/minecraftforge/'):
                _, key, desc = pool[sig]
                links.add((name(cls), 'field' if tag == 9 else 'method', pool[key], pool[desc]))
    return owner, access, parents, members, classes, links


@lru_cache(maxsize=1024)
def read_api(data):
    return classfile(data)[:4]


def surface(archives, classes, links):
    def get(owner):
        for arch in archives:
            try:
                return read_api(arch.read(owner + '.class'))
            except KeyError:
                continue
        raise KeyError(owner)

    def resolve(owner, key):
        _, _, parents, members = get(owner)
        if key in members:
            return members[key]
        for parent in parents:
            if parent.startswith('net/minecraftforge/'):
                try:
                    return resolve(parent, key)
                except KeyError:
                    pass
        raise KeyError((owner, key))

    return ({c: get(c)[1] & 0x201 for c in classes},  # public / interface
            {link: resolve(link[0], link[1:]) for link in links})


def audit(jar, low, high, metadata, cache):
    with ZipFile(jar) as z:
        desc = tomllib.loads(z.read('META-INF/mods.toml').decode())
        bounds = {d['modId']: d['versionRange'] for d in desc['dependencies']['mcs_bridge']}
        mc, = re.fullmatch(r'\[([0-9.]+)\]', bounds['minecraft']).groups()
        if bounds['forge'] != forge_range(mc, low, high, desc['mods'][0]['version']):
            raise ValueError('Bounds do not match candidate')
        classes, links = set(), set()
        for n in z.namelist():
            if n.endswith('.class'):
                _, _, _, _, cc, ll = classfile(z.read(n))
                classes.update(cc); links.update(ll)
    parts = lambda v: tuple(map(int, v.split('.')))
    versions = sorted({v.text.split('-')[1] for v in ElementTree.parse(metadata).findall('.//version')
                       if v.text.startswith(mc + '-') and len(v.text.split('-')) == 2 and
                       parts(low) <= parts(v.text.split('-')[1]) <= parts(high)}, key=parts)
    if versions[0] != low or versions[-1] != high:
        raise ValueError('Missing bounds in Maven version list')
    baseline = None
    buses = set()
    for forge in versions:
        pair = f'{mc}-{forge}'
        with ZipFile(cache / f'forge-{pair}-shim.jar') as shim, ExitStack() as stack:
            archives = []
            for row in shim.read('bootstrap-shim.list').decode().splitlines():
                expected, coord, rel = row.split('\t')
                group, artifact, version, *kind = coord.split(':')
                if group != 'net.minecraftforge' or not (artifact in {
                    'eventbus','fmlcore','forgespi','javafmllanguage'
                } or (artifact == 'forge' and kind == ['universal'])):
                    continue
                if artifact == 'eventbus':
                    buses.add(version)
                data = (cache / Path(rel).name).read_bytes()
                if sha256(data).hexdigest() != expected:
                    raise ValueError(f'{pair}: shim hash mismatch for {rel}')
                archives.append(stack.enter_context(ZipFile(BytesIO(data))))
            try:
                api = surface(archives, classes, links)
            except KeyError as e:
                raise ValueError(f'{pair}: unresolved Forge link: {e}') from e
            if baseline is None:
                baseline = api
            elif api != baseline:
                raise ValueError(f'{pair}: class or static/instance flags differ from oldest endpoint')
    return dict(minecraft=mc, count=len(versions), classes=len(classes), members=len(links),
                eventbus=sorted(buses), versions=versions)


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    for key in ('jar', 'low', 'high', 'metadata', 'cache'):
        parser.add_argument(key, type=str if key in ('low','high') else Path)
    print(json.dumps(audit(**vars(parser.parse_args()))))
