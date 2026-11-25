#!/usr/bin/env python3
"""Compare the rejected 0.3.1 and replacement collections, without modifying either."""
import argparse
import hashlib
from pathlib import Path
from zipfile import ZipFile


def check(old, new):
    rejected = 'ff8ae0493f496fb91578e2ccea932f592e63b2f8b3f3e4af69eb276108daa178'
    sums = (old / 'SHA256SUMS').read_bytes()
    if hashlib.sha256(sums).hexdigest() != rejected:
        raise ValueError('expected the rejected R1 checksum list')
    names = set()
    jars = descriptors = 0
    for row in sums.decode().splitlines():
        digest, name = row.split('  ')
        names.add(name)
        a, b = old / name, new / name
        if hashlib.sha256(a.read_bytes()).hexdigest() != digest:
            raise ValueError(f'unexpected R1 input: {name}')
        with ZipFile(a) as before, ZipFile(b) as after:
            if sorted(before.namelist()) != sorted(after.namelist()):
                raise ValueError(f'file inventory changed: {name}')
            changed = False
            for entry in before.namelist():
                expected = before.read(entry)
                if entry in ('META-INF/mods.toml', 'META-INF/neoforge.mods.toml'):
                    if expected.count(b'="(,)"') != 3:
                        raise ValueError(f'unexpected R1 predicates: {name}:{entry}')
                    expected = expected.replace(b'="(,)"', b'="(,1),[1,)"')
                    changed = True
                    descriptors += 1
                if after.read(entry) != expected:
                    raise ValueError(f'unexpected R2 payload: {name}:{entry}')
            if not changed and a.read_bytes() != b.read_bytes():
                raise ValueError(f'unchanged profile hash drift: {name}')
            jars += changed
    if names != {p.name for p in new.glob('*.jar')} or (len(names), jars, descriptors) != (50, 45, 50):
        raise ValueError(f'unexpected replacement matrix: {len(names)}, {jars}, {descriptors}')
    print('PASS: 45 changed JARs, 50 descriptor-only replacements, 5 byte-identical JARs')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('rejected', type=Path)
    parser.add_argument('replacement', type=Path)
    args = parser.parse_args()
    check(args.rejected, args.replacement)
