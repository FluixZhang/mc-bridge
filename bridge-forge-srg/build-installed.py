"""Build against the exact installed Forge SRG server, offline and read-only."""
import re
import argparse
import hashlib
import json
import os
from pathlib import Path
import subprocess
import tempfile
import zipfile
from release import VERSION, promote

HERE = Path(__file__).resolve().parent
ROOT = HERE.parent
FART = '5ab8f827687e7b151b113908a3c9e2ae897f737414ac4750dda6a41650be4f1a'
CLASSIC = {
    '1.20-46.0.14': ('9357a3ebdc113e39a535d47c5300dbcca943261a12ddda4861949e1e88d785d6',
    'ff41c542cec182ce74508a5e42194e0f4009341de75f0a7bf770d18cf701d56b',
    '1e4337e28a2b2e1be365caaead12c6b6cc9368f782f879669fc5f3a475ac18af',
    '87960812690dcde8ef67401ed53e50fbfa2166b9ec31f1274d6bbdb5d358112e',
    '0d54ec163ae253cd385487cfa891b203075daa6825fb059cd6e1784859e48643'),
    '1.20.2-48.1.0': ('10c3f124c8c6b9c2550e0003ebf014c8d24f8ef6b4b9d76fd4619cdc6013eef6',
    '1daee4838569ad46e41f0a6f459684c500c7f2685356a40cfb7e838d6e78eae8',
    '694a59b34ae9f85be30c1fd240504397acd0fcb7865e4baf6dd2a7e37800c7f6',
    'd2e9d78ee5e4148555d1af15c85914968c8f0bbd5b4b18366c9e09937fbafa8c',
    'b76c87f970946ea15bea101d3209330eedfb8e714012cacc3a4d83ba56a9aa74')}
SHIM = {'1.20.3-49.0.2': ['91cad8c6937f37323e783f15899c02bafa8de0af548f8aa4b6f5c88807498849',
                   '4c9d41fda2f0dc080c82efa86981d27922bd56fd66b1ff0778c8a391d0f3cb2f',
                   '1995871b60d676c9eea8da191cd97b28defbb261c51bb945119d78f4d75636be'],
 '1.20.4-49.2.13': ['29ad30e9be1d24a34d3959c225e6f9ca10636a8ed622291f99da3d10fb068f7f',
                    '4c9d41fda2f0dc080c82efa86981d27922bd56fd66b1ff0778c8a391d0f3cb2f',
                    '1995871b60d676c9eea8da191cd97b28defbb261c51bb945119d78f4d75636be']}
SRGUTILS = '1aaf0178677961242c52e101c1ba8e1ee96dad054295e20eb15b98f4e6fe2e3d'

def checked(path, expected, algo='sha256'):
    if hashlib.new(algo, path.read_bytes()).hexdigest() != expected:
        raise ValueError(f'wrong {algo}: {path}')
    return path

def one(paths):
    result, = paths
    return result

def build(args, work):
    runtime, jdk = args.runtime.resolve(), args.jdk.resolve() / 'bin'
    version = '0.3.1' if args.release031 else VERSION
    pair = args.pair
    mc, forge = pair.split('-')
    libs = runtime / 'libraries'
    forge_dir = libs / 'net/minecraftforge/forge' / pair
    patched = forge_dir / f'forge-{pair}-server.jar'
    java = [jdk / 'java', '-XX:ActiveProcessorCount=2', '-Xmx768m']
    def invoke(cmd):
        subprocess.run(list(map(str, cmd)), cwd=work, check=True)
    def remap(source, dest, mapping, *opts):
        invoke([*java, '-jar', checked(args.renamer.resolve(), FART), '--input', source,
                '--output', dest, '--names', mapping, '--threads', '2', *opts])

    if pair in CLASSIC:
        installer_hash, vanilla_hash, srg_hash, names_hash, merged_hash = CLASSIC[pair]
        installer = checked(args.installer.resolve(), installer_hash)
        vanilla = checked(libs/f'net/minecraft/server/{mc}/server-{mc}.jar', vanilla_hash)
        with zipfile.ZipFile(installer) as archive:
            profile = json.loads(archive.read('install_profile.json'))
            game_metadata = json.loads(archive.read('version.json'))
        # Vanilla libraries plus Forge's declared loader/runtime dependencies. Omit installer tools.
        with zipfile.ZipFile(vanilla) as archive:
            cp = [checked(libs/p, digest) for digest, _, p in
                  (r.split('\t') for r in archive.read('META-INF/libraries.list').decode().splitlines())]
        for lib in game_metadata['libraries'] + [l for l in profile['libraries'] if f':{pair}' in l['name']]:
            a = lib['downloads']['artifact']
            cp.insert(0, checked(libs/a['path'], a['sha1'], 'sha1'))
        cp = list(dict.fromkeys(cp))
        checked(patched, profile['data']['PATCHED_SHA']['server'].strip("'"), 'sha1')
        original = checked(one(libs.glob(f'net/minecraft/server/{mc}-*/*-srg.jar')), srg_hash)
        # This installer emits only modified classes in its patched server JAR.
        combined = work/'patched.jar'
        with zipfile.ZipFile(original) as base, zipfile.ZipFile(patched) as delta, zipfile.ZipFile(combined,'w') as out:
            for p in sorted(set(base.namelist()) | set(delta.namelist())):
                if p.endswith('.class'):
                    out.writestr(p, (delta if p in delta.NameToInfo else base).read(p))
        patched = combined
        named_obf = checked(one(libs.glob(f'net/minecraft/server/{mc}-*/*-mappings.txt')), names_hash)
        obf_srg = checked(one(libs.glob(f'de/oceanlabs/mcp/mcp_config/{mc}-*/*-merged.txt')), merged_hash)
    else:
        # The shim lists canonical runtime artifacts, not installer tools or stale libraries.
        shim = runtime / f'forge-{pair}-shim.jar'
        checked(shim, SHIM[pair][0])
        cp = []
        with zipfile.ZipFile(shim) as jar:
            for row in jar.read('bootstrap-shim.list').decode().splitlines():
                digest, _, path = row.split('\t')
                dep = (libs / path).resolve()
                if not dep.is_relative_to(libs.resolve()):
                    raise ValueError(path)
                cp.append(checked(dep, digest))
        if pair == '1.20.3-49.0.2':
            # The first shim loads the patched game separately from its dependency list.
            checked(patched, 'b5465c7263650fe2bfde7c999871450b6c3505db94185df122350e4a7d2aec27')
        elif patched not in cp:
            raise ValueError('Missing exact patched server on shim classpath')
        named_obf = checked(one(libs.glob(f'net/minecraft/server/{mc}-*/*-mappings.tsrg')),
                            SHIM[pair][1])
        obf_srg = checked(one(libs.glob(f'de/oceanlabs/mcp/mcp_config/{mc}-*/*-merged.tsrg')),
                          SHIM[pair][2])
    tools = checked(args.srgutils.resolve(), SRGUTILS)
    to_srg, to_named = work/'toSrg.tsrg', work/'toNamed.tsrg'
    invoke([*java, '-cp', tools, HERE/'ComposeMappings.java', named_obf, obf_srg, to_srg, to_named])
    named = work/'named.jar'
    remap(patched, named, to_named)

    dirs = ['bridge-common/src/main', 'bridge-forge-modern/src/main', 'bridge-forge-modern/src/classic',
            'bridge-forge-modern/src/bus6', 'bridge-neoforge-chat/src/main', {'1.20.2': 'bridge-forge-srg/src/1.20.2',
            '1.20': 'bridge-forge-1.20.1/src/main'}.get(mc, 'bridge-forge-runtime/src/main')]
    sources = sorted(p for d in dirs for p in (ROOT/d/'java').rglob('*.java') if '/neoforge/chat/mixin/' not in str(p))
    classes = work/'classes'
    classes.mkdir()
    invoke([jdk/'javac', '-proc:none', '--release', '17', '-cp', os.pathsep.join(map(str, [named]+[d for d in cp if d != patched])),
            '-d', classes, *sources])
    devjar, srgjar = work/'dev.jar', work/'srg.jar'
    with zipfile.ZipFile(devjar, 'w') as jar:
        for c in sorted(classes.rglob('*.class')):
            jar.write(c, c.relative_to(classes))
    remap(devjar, srgjar, to_srg, '--lib', named)

    out = HERE/'build'/pair/'candidate'
    out.mkdir(parents=True, exist_ok=True)
    artifact = out/f'mc-bridge-forge-{pair}-{version}.jar'
    toml = (ROOT/'bridge-forge-runtime/src/main/resources/META-INF/mods.toml').read_text()
    declaration = f'[{forge}]'
    if args.release031:
        row = json.loads((ROOT/'release/forge-0.3.1.json').read_text())[mc]
        if row['pin'] != forge:
            raise ValueError(f'Unexpected 0.3.1 compile tuple: {pair}')
        declaration = row['loader']
    for key, val in dict(bridgeVersion=version, fmlMajor=forge.split('.')[0], forgeRange=declaration, mcVersion=mc).items():
        toml = toml.replace('${'+key+'}', val)
    if args.release031:
        toml = re.sub(r'^(loaderVersion|versionRange)="[^"]+"$', r'\1="(,1),[1,)"', toml, flags=re.MULTILINE)
    mixin = 'mcs_bridge.forge.chat.json'
    manifest = f'Manifest-Version: 1.0\r\nImplementation-Version: {version}\r\nMCS-Protocol: 1\r\nMixinConfigs: {mixin}\r\n\r\n'
    if args.release031:
        manifest = manifest.rstrip('\r\n') + f'\r\nMCS-Build-Profile: mc-bridge-forge-{pair}\r\n\r\n'
    entries = {'META-INF/MANIFEST.MF': manifest.encode(), 'META-INF/mods.toml': toml.encode(),
               mixin: (ROOT/'bridge-forge-modern/src/main/resources'/mixin).read_bytes()}
    with zipfile.ZipFile(srgjar) as jar:
        entries.update({p:jar.read(p) for p in jar.namelist() if p.startswith('dev/mcs/bridge/') and p.endswith('.class')})
    with zipfile.ZipFile(artifact, 'w') as jar:
        for name, data in sorted(entries.items()):
            jar.writestr(zipfile.ZipInfo(name), data, compress_type=zipfile.ZIP_DEFLATED)
    state = 'release' if not args.release031 and promote(pair) else 'candidate only'
    print(artifact, hashlib.sha256(artifact.read_bytes()).hexdigest(), state)

if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('pair', choices=[*CLASSIC, *SHIM])
    for name in ('runtime','jdk','renamer','srgutils'):
        parser.add_argument(name, type=Path)
    parser.add_argument('--release031', action='store_true', help='build fresh 0.3.1 bytes without historical promotion')
    parser.add_argument('--installer', type=Path, help='Original installer JAR (classic layouts only)')
    args = parser.parse_args()
    if args.pair in CLASSIC and not args.installer:
        parser.error('Classic layout requires --installer')
    with tempfile.TemporaryDirectory() as tmp:
        build(args, Path(tmp))
