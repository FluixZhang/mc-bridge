"""Promote a local candidate only when its bytes and archived player proof match the release gate."""
import argparse
import hashlib
import json
from pathlib import Path
from tempfile import NamedTemporaryFile

HERE = Path(__file__).resolve().parent
VERSION = '0.1.19'


def replace(path, data):
    # Readers see a complete file. Write the manifest last as the discovery marker.
    with NamedTemporaryFile(dir=path.parent, delete=False) as temp:
        temp.write(data)
    Path(temp.name).chmod(0o644)
    Path(temp.name).replace(path)


def promote(pair):
    approved = json.loads((HERE/'verified.json').read_text())
    if pair not in approved:
        return False
    mc, forge = pair.split('-')
    root = HERE/'build'/pair
    name = f'mc-bridge-forge-{pair}-{VERSION}.jar'
    data = (root/'candidate'/name).read_bytes()
    digest = hashlib.sha256(data).hexdigest()
    if approved[pair] != digest:
        return False
    proof = json.loads((HERE/'evidence'/f'{pair}.json').read_text())
    hello = proof['hello']
    if not (proof['players'] is True and proof['exit_code'] == 0 and proof['sha256'] == digest and
            (hello['protocol'], hello['loader'], hello['mc_version'], hello['loader_version'], hello['bridge_version']) ==
            (1, 'forge', mc, forge, VERSION)):
        raise ValueError('Player evidence does not match this release')
    manifest = dict(schema=1, artifact_id=Path(name).stem, bridge_version=VERSION, protocol=1,
                    loader='forge', mc_versions=[mc], loader_versions=[forge], java_major=17,
                    size=len(data), file=name, sha256=digest)
    release = root/'libs'
    release.mkdir(exist_ok=True)
    replace(release/name, data)
    replace(release/'manifest.json', (json.dumps(manifest, indent=2)+'\n').encode())
    return True


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('pair')
    args = parser.parse_args()
    if not promote(args.pair):
        raise SystemExit('No verified release for these bytes')
