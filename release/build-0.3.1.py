#!/usr/bin/env python3
"""Build, check and collect the explicit 0.3.1 runtime matrix. No installer, server or service calls."""
import argparse
from io import BytesIO
import hashlib
import json
import os
import subprocess
import tempfile
import tomllib
import zipfile
from pathlib import Path

HERE = Path(__file__).resolve().parent
ROOT = HERE.parent
VERSION = '0.3.1'
FORGE = json.loads((HERE / 'forge-0.3.1.json').read_text())
NEO = json.loads((HERE / 'neo-runtime-0.3.1.json').read_text())
SRG = {'1.20', '1.20.2', '1.20.3', '1.20.4'}
# Dedicated NeoGradle source sets (not identical to the runtime-based adapters).
FIXED = {'1.20.2': '-1.20.2', '1.20.4': '', '1.20.6': '-1.20.6', '1.21.1': '-1.21',
         '26.1': '-26.1.0', '26.1.1': '-26.1.1'}


def paths():
    def jar(module, libs, name):
        return ROOT / module / 'build' / libs / f'mc-bridge-{name}-{VERSION}.jar'
    for major in (17, 21, 25):
        yield jar('bridge-fabric', VERSION + ('/libs' if major == 17 else f'/libs/java{major}'), f'fabric-java{major}')
    for mc, module in [('1.7.10', 'bridge-forge-1.7.10'), ('1.12.2', 'bridge-forge')]:
        yield jar(module, 'libs', f'forge-{mc}')
    for mc, row in FORGE.items():
        pair = f'{mc}-{row["pin"]}'
        if mc in SRG:
            yield jar('bridge-forge-srg', f'{pair}/candidate', 'forge-' + pair)
        elif mc == '1.20.1':
            yield jar('bridge-forge-1.20.1', VERSION + '/libs', 'forge-' + mc)
        else:
            module = 'bridge-forge-26-runtime' if mc.startswith('26.') else 'bridge-forge-runtime'
            yield jar(module, f'{pair}/{VERSION}/libs', 'forge-' + pair)
    yield jar('bridge-neoforge-1.20.1', VERSION + '/libs', 'neoforge-1.20.1-47.1.106')
    for mc, suffix in FIXED.items():
        yield jar('bridge-neoforge' + suffix, 'libs', 'neoforge-' + mc)
    for mc, pin in NEO.items():
        yield jar('bridge-neoforge-runtime', pin + '/libs', f'neoforge-{mc}-{pin}')


def compile_all(inputs):
    base = [str(ROOT / 'gradlew'), '--configure-on-demand', '--max-workers=2', '-PbridgeRelease031']
    def gradle(*args):
        subprocess.run(base + list(args), cwd=ROOT, check=True)
    def path(*parts):
        return str(Path(inputs['runtime_root']).resolve().joinpath(*parts))
    gradle(':bridge-common:classes', ':bridge-fabric:check', ':bridge-forge:jar', ':bridge-forge-1.7.10:jar')
    gradle('-PneoForge47Fork', ':bridge-forge-1.20.1:reobfJar', ':bridge-neoforge-1.20.1:reobfJar')
    gradle('-Pneoforge2610Runtime=' + path('neoforge', '26.1.0.19-beta'),
           '-Pneoforge2611Runtime=' + path('neoforge', '26.1.1.15-beta'), ':bridge-common:classes',
           *[':bridge-neoforge' + suffix + ':jar' for suffix in FIXED.values()])
    for mc, row in FORGE.items():
        pin = row['pin']; pair = mc + '-' + pin; runtime = path('forge', pair)
        if mc in SRG:
            args = ['python3', 'bridge-forge-srg/build-installed.py', pair, runtime, inputs['jdk17'],
                    inputs['renamer'], inputs['srgutils'], '--release031']
            if mc in ('1.20', '1.20.2'):
                args += ['--installer', str(Path(runtime) / 'installer.jar')]
            subprocess.run(args, cwd=ROOT, check=True)
        elif mc != '1.20.1':
            prop, mod = ('forge26Runtime', 'bridge-forge-26-runtime') if mc.startswith('26.') else ('forgeRuntime', 'bridge-forge-runtime')
            if sorted(p.name for p in Path(runtime).glob('forge-*-shim.jar')) != [f'forge-{pair}-shim.jar']:
                raise ValueError(f'Expected the exact installed Forge shim for {pair}: {runtime}')
            gradle(f'-P{prop}={runtime}', f':{mod}:jar')
    for mc, pin in NEO.items():
        runtime = Path(path('neoforge', pin))
        args = (runtime / f'libraries/net/neoforged/neoforge/{pin}/unix_args.txt').read_text().splitlines()
        if f'--fml.mcVersion {mc}' not in args or f'--fml.neoForgeVersion {pin}' not in args:
            raise ValueError(f'Unexpected NeoForge runtime for {mc}/{pin}: {runtime}')
        gradle('-PneoRuntime=' + str(runtime), ':bridge-neoforge-runtime:jar')


def collect(out):
    # Do not glob historical/build intermediates, create synthetic versions, or emit compatibility claims.
    if out.is_symlink() or out.exists():
        raise FileExistsError(out)
    with tempfile.TemporaryDirectory(dir=out.parent) as tmp:
        bundle = Path(tmp) / 'bundle'; bundle.mkdir()
        lines = []; seen = set()
        for jar in sorted(paths(), key=lambda p: p.name):
            data = jar.read_bytes(); digest = hashlib.sha256(data).hexdigest()
            if digest in seen or (bundle / jar.name).exists():
                raise ValueError(f'duplicate release artifact: {jar}')
            seen.add(digest)
            with zipfile.ZipFile(BytesIO(data)) as z:
                if (z.testzip() or f'Implementation-Version: {VERSION}' not in z.read('META-INF/MANIFEST.MF').decode().splitlines()
                        or not any(n.startswith('dev/mcs/bridge/') and n.endswith('.class') for n in z.namelist())):
                    raise ValueError(f'not a final bridge JAR: {jar}')
                if 'fabric.mod.json' not in z.namelist():
                    expected_profile = jar.stem.removesuffix('-' + VERSION)
                    if f'MCS-Build-Profile: {expected_profile}' not in z.read('META-INF/MANIFEST.MF').decode().splitlines():
                        raise ValueError(f'wrong build profile: {jar}')
                if 'fabric.mod.json' in z.namelist():
                    meta = json.loads(z.read('fabric.mod.json'))
                    identity = (meta['id'], meta['version'])
                    if meta['depends'] != {k: '*' for k in ('minecraft', 'fabricloader', 'java')}:
                        raise ValueError(f'restricted Fabric dependencies: {jar}')
                    major = jar.name.split('java')[1].split('-')[0]
                    if f'MCS-Target-Java: {major}' not in z.read('META-INF/MANIFEST.MF').decode().splitlines():
                        raise ValueError(f'wrong Fabric profile marker: {jar}')
                    for entry in meta['entrypoints']['server']:
                        z.getinfo(entry.replace('.', '/') + '.class')
                elif 'mcmod.info' in z.namelist():
                    meta, = json.loads(z.read('mcmod.info')); identity = (meta['modid'], meta['version'])
                    entry, = [n for n in z.namelist() if n.startswith('dev/mcs/bridge/forge') and n.endswith('Mod.class')]
                    annotation = subprocess.check_output(['javap', '-v', '-classpath', str(jar),
                        entry.removesuffix('.class').replace('/', '.')], text=True)
                    if ('mcversion' in meta or 'acceptedMinecraftVersions="(,1),[1,)"' not in annotation
                            or f'version="{VERSION}"' not in annotation or 'modid="mcs_bridge"' not in annotation):
                        raise ValueError(f'wrong legacy FML annotation/hello binding: {jar}')
                else:
                    descriptors = [n for n in ('META-INF/neoforge.mods.toml', 'META-INF/mods.toml') if n in z.namelist()]
                    if not descriptors:
                        raise ValueError(f'missing loader descriptor: {jar}')
                    for descriptor in descriptors:
                        toml = tomllib.loads(z.read(descriptor).decode()); mod, = toml['mods']
                        identity = (mod['modId'], mod['version'])
                        loader_id = 'neoforge' if 'neoforge' in jar.name and 'neoforge-1.20.1-' not in jar.name else 'forge'
                        deps = {d['modId']: d['versionRange'] for d in toml['dependencies']['mcs_bridge']}
                        if (identity != ('mcs_bridge', VERSION) or toml['loaderVersion'] != '(,1),[1,)' or
                                deps != {'minecraft': '(,1),[1,)', loader_id: '(,1),[1,)'}):
                            raise ValueError(f'incorrect {descriptor}: {jar}')
                if identity != ('mcs_bridge', VERSION):
                    raise ValueError(f'wrong loader identity {identity}: {jar}')
            (bundle / jar.name).write_bytes(data)
            lines.append(f'{digest}  {jar.name}\n')
        if len(lines) != 50:
            raise ValueError(f'incomplete runtime matrix: {len(lines)}')
        (bundle / 'SHA256SUMS').write_text(''.join(lines))
        out.mkdir(); os.replace(bundle, out)
    return len(lines)


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--inputs', type=Path, help='compile first using the documented trusted runtime layout (JSON)')
    parser.add_argument('new_output', type=Path, help='new build-only directory with an existing parent')
    a = parser.parse_args()
    if a.inputs:
        compile_all(json.loads(a.inputs.read_text()))
    print(collect(a.new_output), 'runtime JARs:', a.new_output)
