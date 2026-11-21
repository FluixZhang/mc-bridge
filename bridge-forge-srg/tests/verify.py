"""Run both existing acceptance probes against one exact SRG candidate. No seed writes."""
import argparse
import json
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile

MODULE = Path(__file__).resolve().parents[1]
ROOT = MODULE.parent


def run(cmd, output):
    result = subprocess.run([sys.executable, *map(str, cmd)], check=True, stdout=subprocess.PIPE)
    output.write_text(json.dumps(json.loads(result.stdout), indent=2) + '\n')


def verify(args, stage):
    mc, forge = args.pair.split('-')
    source = args.seed.resolve()
    jar = MODULE/'build'/args.pair/'candidate'/f'mc-bridge-forge-{args.pair}-0.1.19.jar'
    eula = args.eula.resolve(strict=True)
    settings = [l.strip() for l in eula.read_text().splitlines() if l.strip() and not l.lstrip().startswith(('#', '!'))]
    if settings != ['eula=true']:
        raise ValueError('An already accepted disposable test EULA is required')
    (stage/'eula.txt').symlink_to(eula)
    libraries = stage/'libraries'
    directory = Path('net/minecraftforge/forge')/args.pair
    shim = f'forge-{args.pair}-shim.jar'
    if (source/shim).is_file():
        (stage/shim).symlink_to(source/shim)
    if not (source/'libraries'/directory/'unix_args.txt').is_file() and args.pair == '1.20.3-49.0.2':
        # The historical 49.0.2 installer provides only a runnable shim. Adapt the probe
        # input in a disposable directory, never fabricate a patched server or edit the seed.
        shutil.copytree(source/'libraries', libraries)
        (libraries/directory/'unix_args.txt').write_text(f'-jar\n{shim}\n')
    else:
        libraries.symlink_to(source/'libraries', target_is_directory=True)
    args.output.mkdir(parents=True, exist_ok=True)
    run([ROOT/'tests/parity_smoke.py', '--jar', jar, '--bridge-version', '0.1.19', '--loader', 'forge',
         '--mc', mc, '--loader-version', forge, '--seed', stage, '--eula', eula, '--java', args.java],
        args.output/f'{args.pair}-parity.json')
    run([ROOT/'bridge-forge-modern/tests/live.py', stage, jar, args.java, '--players', '--candidate',
         mc, forge, '0.1.19'], args.output/f'{args.pair}-players.json')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('pair', choices=['1.20-46.0.14', '1.20.2-48.1.0', '1.20.3-49.0.2', '1.20.4-49.2.13'])
    for name in ['seed','eula','java','output']:
        parser.add_argument('--'+name, type=Path, required=True)
    args = parser.parse_args()
    with tempfile.TemporaryDirectory(prefix='mcs-forge-srg-') as tmp:
        verify(args, Path(tmp))
