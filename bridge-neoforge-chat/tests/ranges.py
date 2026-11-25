"""Check built NeoForge JAR descriptors against their release manifests (Python 3.11+)."""
import argparse
import hashlib
import json
import re
import tomllib
import zipfile
from pathlib import Path


def check(libs):
    manifest = json.loads((libs / 'manifest.json').read_text())
    jar = libs / manifest['file']
    mc, = manifest['mc_versions']
    loader, = manifest['loader_versions']
    assert jar.stat().st_size == manifest['size'], jar
    assert hashlib.sha256(jar.read_bytes()).hexdigest() == manifest['sha256'], jar
    bounds = re.fullmatch(r'>=([\d.]+) <=([\d.]+)', loader)
    loader_range = f'[{bounds[1]},{bounds[2]}]' if bounds else f'[{loader}]'
    if manifest['bridge_version'] == '0.1.21':
        floor = bounds[1] if bounds else loader
        line = list(map(int, floor.split('.')[:-1]))
        line[-1] += 1
        loader_range = f"[{floor},{'.'.join(map(str, line))}.0)"
    fork = mc == '1.20.1'
    names = ['META-INF/mods.toml' if fork else 'META-INF/neoforge.mods.toml']
    if bounds or mc == '1.20.3':
        names.append('META-INF/mods.toml')
    with zipfile.ZipFile(jar) as archive:
        for name in names:
            descriptor = tomllib.loads(archive.read(name).decode())
            assert descriptor['mods'][0]['version'] == manifest['bridge_version'], jar
            ranges = {dep['modId']: dep['versionRange'] for dep in descriptor['dependencies']['mcs_bridge']}
            assert ranges['forge' if fork else 'neoforge'] == loader_range and ranges['minecraft'] == f'[{mc}]', (jar, ranges)
        # The adapter entrypoint, not the bundled common classes, must match
        # the Java major the installer advertises.
        entries = [n for n in archive.namelist() if re.fullmatch(r'dev/mcs/bridge/neoforge/(?:modern/|v26/)?McsBridge(?:Modern|26)?\.class', n)]
        if fork:
            entries = [n for n in archive.namelist() if n.endswith('/McsBridgeForgeModern.class')]
        entry, = entries
        assert int.from_bytes(archive.read(entry)[6:8], 'big') == manifest['java_major'] + 44, jar
    print(mc, loader_range, jar.name)
    return manifest


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--all-runtimes', action='store_true', help='require every live-tested runtime manifest')
    args = parser.parse_args()
    bundles = []
    candidates = []
    for build in sorted(Path(__file__).resolve().parents[2].glob('bridge-neoforge*/build.gradle')):
        if build.parent.name == 'bridge-neoforge-runtime':
            for row in json.loads((build.parent / 'verified.json').read_text()):
                candidates.append(row)
                libs = build.parent / 'build' / row['neoforge'] / 'libs'
                if args.all_runtimes or (libs / 'manifest.json').exists():
                    check(libs)
                    assert json.loads((libs / 'manifest.json').read_text())['sha256'] == row['sha256'], libs
        else:
            bundles.append(check(build.parent / 'build/libs'))
    # Publishing an exact build at the same bridge version as an already
    # eligible bundled release leaves two equally ranked choices.
    pairs = [(row['mc'], row['neoforge']) for row in candidates]
    assert len(set(pairs)) == len(pairs), 'duplicate tested pairs'
    for row in candidates:
        for bundle in bundles:
            if row['mc'] not in bundle['mc_versions'] or row['bridge_version'] != bundle['bridge_version']:
                continue
            for selector in bundle['loader_versions']:
                bounds = re.fullmatch(r'>=([\d.]+) <=([\d.]+)', selector)
                if bounds:
                    parts = lambda v: tuple(map(int, v.split('-')[0].split('.')))
                    assert not parts(bounds[1]) <= parts(row['neoforge']) <= parts(bounds[2]), row
                else:
                    assert selector != row['neoforge'], row
