"""Build Forge range artifacts from digest-pinned, live-tested exact releases (Python 3.11+)."""
import argparse
import hashlib
import json
import tomllib
from collections import Counter
from io import BytesIO
from pathlib import Path
from zipfile import ZIP_DEFLATED, ZipFile, ZipInfo

from named import check_live
from declaration import CURRENT, HISTORICAL, forge_range

HERE = Path(__file__).resolve().parent
ROOT = HERE.parent
DESCRIPTOR = 'META-INF/mods.toml'
MANIFEST = 'META-INF/MANIFEST.MF'


def load(path):
    return json.loads(path.read_text())


def sha(data):
    return hashlib.sha256(data).hexdigest()


def source(mc, forge):
    pair = f'{mc}-{forge}'
    if mc.startswith('26.'):
        module = ROOT / 'bridge-forge-26-runtime'
        entries = load(module / 'tests/evidence-0.1.19.json')['verified']
        row, = [r for r in entries if (r['mc'], r['forge']) == (mc, forge)]
        digest = row['jar_sha256']
    elif mc in {'1.20.3', '1.20.4'}:
        module = ROOT / 'bridge-forge-srg'
        digest = load(module / 'verified.json')[pair]
    else:
        ledger = load(ROOT / 'bridge-forge-modern/tests/evidence-0.1.19.json')
        row, = [r for r in ledger['cases'] if (r['minecraft'], r['forge']) == (mc, forge)]
        if any((r['minecraft'], r['forge']) == (mc, forge) for r in ledger['not_accepted']):
            raise ValueError(f'Rejected Forge runtime: {pair}')
        digest = row['sha256']
        module = ROOT / 'bridge-forge-runtime'
    libs = module / 'build' / pair / 'libs'
    if mc == '1.20.1':
        libs = ROOT / 'bridge-forge-1.20.1/build/libs'
    jar, = libs.glob('*-0.1.19.jar')
    data = jar.read_bytes()
    if sha(data) != digest:
        raise ValueError(f'Incorrect exact JAR: {jar}')
    with ZipFile(BytesIO(data)) as archive:
        return {n: archive.read(n) for n in archive.namelist() if not n.endswith('/')}


def replace(data, old, new):
    if data.count(old.encode()) != 1:
        raise ValueError(f'Missing/ambiguous metadata: {old}')
    return data.replace(old.encode(), new.encode())


def payload(mc, forge, low, high, version):
    files = source(mc, forge)
    deps = tomllib.loads(files[DESCRIPTOR].decode())['dependencies']['mcs_bridge']
    if {r['modId']: r['versionRange'] for r in deps} != {'forge': f'[{forge}]', 'minecraft': f'[{mc}]'}:
        raise ValueError('Unexpected dependencies in approved JAR')
    files[DESCRIPTOR] = replace(files[DESCRIPTOR], f'versionRange="[{forge}]"', f'versionRange="{forge_range(mc, low, high, version)}"')
    files[DESCRIPTOR] = replace(files[DESCRIPTOR], 'version="0.1.19"', f'version="{version}"')
    files[MANIFEST] = replace(files[MANIFEST], 'Implementation-Version: 0.1.19', f'Implementation-Version: {version}')
    return files


def check_samples(mc, digest, runs, version):
    for forge, summary in runs.items():
        report = load(HERE / 'evidence/gameplay' / f'{mc}-{forge}.json')
        hello = report['hello']
        identity = [hello[k] for k in ('protocol', 'loader', 'mc_version', 'loader_version', 'bridge_version')]
        events = Counter(e['event'] for e in report['events'])
        if (identity != [1, 'forge', mc, forge, version] or report['sha256'] != digest or
                type(report['exit_code']) is not int or report['exit_code'] != 0 or events != summary['event_counts']):
            raise ValueError(f'Incorrect gameplay report for {mc}/{forge}')
        if mc.startswith('26.'):
            frames = report['parity']['frames']
            if len(frames) != summary['parity_frames'] or frames[0] != hello:
                raise ValueError(f'Incorrect parity session for {mc}/{forge}')
        elif report['players'] is not True:
            raise ValueError(f'Missing real-player probe for {mc}/{forge}')


def build(mc, *, candidate=False, version=CURRENT):
    matrix = load(HERE / 'matrix.json')
    java21 = mc not in matrix
    named_row = load(HERE / 'named.json')[mc] if java21 else None
    low, high = named_row['endpoints'] if java21 else matrix[mc]
    # Never clear a reviewed generation's manifest while trying new bytes.
    root = HERE / 'build'
    if version != HISTORICAL:
        root = root / version
    out = root / mc / 'libs'
    out.mkdir(parents=True, exist_ok=True)
    manifest = out / 'manifest.json'
    manifest.unlink(missing_ok=True)
    # For SRG we have only one accepted exact artifact. Both actual loader
    # endpoints must pass with the final range bytes before they are released.
    origin = high if mc in {'1.20.3', '1.20.4'} else low
    files = payload(mc, origin, low, high, version)
    if (java21 or mc.startswith('26.')) and files != payload(mc, high, low, high, version):
        raise ValueError('Endpoint executable payloads differ')
    name = f'mc-bridge-forge-{mc}-{low}-{high}-{version}'
    jar = out / (name + '.jar')
    with ZipFile(jar, 'w') as archive:
        for path in sorted(files):
            entry = ZipInfo(path)
            entry.create_system = 3
            entry.external_attr = 0o100644 << 16
            archive.writestr(entry, files[path], compress_type=ZIP_DEFLATED)
    digest = sha(jar.read_bytes())
    if not candidate:
        if java21:
            if digest != named_row['sha256']:
                raise ValueError('Final JAR differs from reviewed bytes')
            check_live(mc, (low, high), version, digest, HERE / 'evidence/named')
        else:
            accepted = load(HERE / 'verified.json').get(mc, {})
            runs = accepted.get('gameplay', {})
            if (digest != accepted.get('sha256') or
                    any(runs.get(v, {}).get('exit_code') != 0 for v in (low, high))):
                raise ValueError('No successful endpoint evidence for these range bytes')
            check_samples(mc, digest, runs, version)
        metadata = dict(schema=1, artifact_id=name, bridge_version=version, protocol=1,
                        loader='forge', mc_versions=[mc], loader_versions=[f'>={low} <={high}'],
                        java_major=21 if java21 else 25 if mc.startswith('26.') else 17,
                        sha256=digest, size=jar.stat().st_size, file=jar.name)
        manifest.write_text(json.dumps(metadata, indent=2) + '\n')
    print(mc, digest, jar)
    return jar


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('mc', choices=sorted(load(HERE / 'matrix.json').keys() | load(HERE / 'named.json').keys()))
    parser.add_argument('--candidate', action='store_true', help='build bytes without importable selection metadata')
    parser.add_argument('--historical', action='store_true', help='rebuild the reviewed 0.1.20 descriptor and bytes')
    args = parser.parse_args()
    build(args.mc, candidate=args.candidate, version=HISTORICAL if args.historical else CURRENT)
