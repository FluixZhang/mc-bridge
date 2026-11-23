"""Disposable exact Forge server probe: live.py SERVER_INSTALL BRIDGE_JAR JAVA [--players].
The seed must already have an accepted EULA. No seed mods, worlds or config are used.
"""
import argparse
import contextlib
import hashlib
import json
import os
import re
from pathlib import Path
import shutil
import socket
import subprocess
import sys
import tempfile
import time
import uuid
import tomllib
import zipfile


def probe(seed, jar, java, players=False, candidate=None):
    digest = hashlib.sha256(jar.read_bytes()).hexdigest()
    assert 'eula=true' in (seed / 'eula.txt').read_text().splitlines()
    if candidate:
        # Deliberately do not create or require importable metadata to test new bytes.
        mc, loader, bridge = candidate
    else:
        manifest = json.loads((jar.parent / 'manifest.json').read_text())
        assert manifest['sha256'] == digest
        mc, = manifest['mc_versions']
        loader, = manifest['loader_versions']
        bridge = manifest['bridge_version']
        assert manifest['file'] == jar.name and jar.stat().st_size == manifest['size']
    with zipfile.ZipFile(jar) as archive:
        descriptor = tomllib.loads(archive.read('META-INF/mods.toml').decode('utf-8'))
        assert descriptor['mods'][0]['version'] == bridge
        bounds = {e['modId']: e['versionRange'] for e in descriptor['dependencies']['mcs_bridge']}
        assert bounds['minecraft'] == f'[{mc}]'
        if candidate and (span := re.fullmatch(r'\[([0-9.]+),([0-9.]+)\]', bounds['forge'])):
            version = lambda v: tuple(map(int, v.split('.')))
            assert version(span[1]) <= version(loader) <= version(span[2])
        else:
            assert bounds['forge'] == f'[{loader}]'
    with tempfile.TemporaryDirectory(prefix='forge-probe-') as tmp:
        root = Path(tmp)
        shutil.copytree(seed / 'libraries', root / 'libraries')
        for shim in seed.glob('*-shim.jar'):
            shutil.copyfile(shim, root / shim.name)
        shutil.copy(seed / 'eula.txt', root)
        (root / 'config').mkdir()
        (root / 'config/fml.toml').write_text('versionCheck=false\n')
        (root / 'mods').mkdir()
        shutil.copy(jar, root / 'mods')
        with socket.socket() as reservation:
            reservation.bind(('127.0.0.1', 0))
            port = reservation.getsockname()[1]
        actor = uuid.UUID(bytes=hashlib.md5(b'OfflinePlayer:AuditPlayer').digest(), version=3)
        (root / 'ops.json').write_text(json.dumps([{'uuid':str(actor), 'name':'AuditPlayer','level':4,'bypassesPlayerLimit':False}]))
        (root / 'server.properties').write_text(f'server-ip=127.0.0.1\nserver-port={port}\nenforce-secure-profile=false\nonline-mode=false\nview-distance=2\nsimulation-distance=2\nlevel-type=minecraft:flat\n')
        with socket.socket(socket.AF_UNIX) as listener:
            path = str(root / 'socket')
            listener.bind(path)
            listener.listen()
            listener.settimeout(1)
            args_file = f'libraries/net/minecraftforge/forge/{mc}-{loader}/unix_args.txt'
            launch = [f'@{args_file}']
            shim_only = (mc, loader) in {('1.20.3', '49.0.1'), ('1.20.3', '49.0.2'), ('1.20.4', '49.0.3')}
            if shim_only and not (root / args_file).is_file():
                # Early Forge 49 installers supply a runnable shim rather than an args file.
                launch = ['-jar', f'forge-{mc}-{loader}-shim.jar']
            proc = subprocess.Popen([java, '-Xmx768M', '-XX:ActiveProcessorCount=2', *launch, 'nogui'],
                cwd=root, stdin=subprocess.PIPE, stdout=sys.stderr, env=os.environ | {
                'MCS_BRIDGE_SOCKET': path, 'MCS_BRIDGE_RUN_ID': 'forge-probe'})
            try:
                deadline = time.monotonic() + 300
                while time.monotonic() < deadline and proc.poll() is None:
                    try:
                        conn, _ = listener.accept()
                        break
                    except socket.timeout:
                        continue
                else:
                    raise RuntimeError(f'server did not connect (exit={proc.poll()})')
                with conn, conn.makefile('rb') as frames:
                    conn.settimeout(15)
                    events = []
                    def wait(test):
                        deadline = time.monotonic() + 15
                        while time.monotonic() < deadline:
                            obj = json.loads(frames.readline())
                            if obj.get('type') == 'event':
                                events.append(obj)
                            if test(obj):
                                return obj
                        raise TimeoutError(events)
                    def send(**fields):
                        conn.sendall(json.dumps(fields).encode() + b'\n')
                    hello = wait(lambda x: x.get('type') == 'hello')
                    assert (hello['mc_version'], hello['loader_version'], hello['bridge_version'], hello['loader']) == (mc, loader, bridge, 'forge'), hello
                    assert {'event_chat','event_server_chat'} <= set(hello['capabilities'])
                    send(type='hello_ack', protocol=1, run_id='forge-probe', telemetry_interval_ms=250)
                    wait(lambda x: x.get('type') == 'telemetry' and x.get('dimensions'))
                    proc.stdin.write(b'list\nme excluded\nsay physical\n')
                    proc.stdin.flush()
                    wait(lambda x: x.get('message') == 'physical')
                    send(type='command', id='panel', command='say panel')
                    assert wait(lambda x: x.get('id') == 'panel')['success']
                    if not any(x.get('message') == 'panel' for x in events):
                        wait(lambda x: x.get('message') == 'panel')
                    send(type='complete', id='complete', buffer='sa', cursor=2)
                    assert 'say' in [e['text'] for e in wait(lambda x: x.get('id') == 'complete')['suggestions']]
                    assert [x['message'] for x in events] == ['physical', 'panel']
                    assert all(x['event']=='chat' and x['source']=='server' and 'player' not in x for x in events)
                    if players:
                        # Our pinned Mineflayer's 1.21.7 lookup falls back to protocol 767;
                        # use its 1.21.8 codec. Both game builds specify protocol 772.
                        # Only the test client codec changes, never the expected server hello.
                        wire_version = '1.21.8' if mc == '1.21.7' else mc
                        helpers = Path(__file__).resolve().parents[2] / 'bridge-fabric/tests'
                        sys.path.insert(0, str(helpers))
                        from gameplay_audit import exercise
                        @contextlib.contextmanager
                        def connect(name):
                            marker = root / (name + '.ready')
                            bot = subprocess.Popen(['node', Path(__file__).with_name('held-player.cjs'), str(port), wire_version, name, marker],
                                                   stdin=subprocess.PIPE, stdout=sys.stderr)
                            try:
                                deadline = time.monotonic() + 35
                                while not marker.exists():
                                    assert bot.poll() is None and time.monotonic() < deadline, name
                                    time.sleep(.05)
                                yield
                                bot.stdin.close()
                                assert bot.wait(10) == 0
                            finally:
                                if bot.poll() is None:
                                    bot.kill()
                                    bot.wait()
                        exercise(mc, connect, lambda fields:send(**fields), wait, events, team_death=True)
                        start = len(events)
                        bot = subprocess.Popen(['node', helpers/'legacy_client.cjs', str(port), wire_version], stdout=sys.stderr)
                        try:
                            wait(lambda x:x.get('event')=='player_join')
                            proc.stdin.write(b'say hello @a\nme excluded\ntellraw @a "not-chat"\n')
                            proc.stdin.flush()
                            send(type='command',id='selector',command='say audit-panel @a')
                            assert wait(lambda x:x.get('id')=='selector')['success']
                            wait(lambda x:x.get('event')=='player_leave')
                            assert bot.wait(10)==0
                        finally:
                            if bot.poll() is None:
                                bot.kill()
                                bot.wait()
                        chats = [e for e in events[start:] if e['event']=='chat']
                        assert sorted(e['message'] for e in chats)==sorted(['audit-public','audit-action','audit-player-say','audit-end','hello AuditPlayer','audit-panel AuditPlayer']), chats
                        for e in chats:
                            if 'AuditPlayer' in e['message']:
                                assert e.get('source')=='server' and 'player' not in e
                            else:
                                assert e['player']['uuid']==str(actor) and 'source' not in e
                    result = {'hello': hello, 'events': events, 'players': players, 'sha256': digest}
            finally:
                if proc.poll() is None:
                    with contextlib.suppress(BrokenPipeError):
                        proc.stdin.write(b'stop\n')
                        proc.stdin.close()  # The disposable launcher has no further console input.
                    try:
                        proc.wait(timeout=60)
                    except subprocess.TimeoutExpired:
                        proc.kill()
                        proc.wait()

            result['exit_code'] = proc.returncode
            print(json.dumps(result))
            assert proc.returncode == 0, proc.returncode


if __name__ == '__main__':
    if not __debug__:
        raise SystemExit('Run without -O: this probe uses assertions')
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ['seed', 'jar', 'java']:
        parser.add_argument(name, type=Path)
    parser.add_argument('--players', action='store_true')
    parser.add_argument('--candidate', nargs=3, metavar=('MC', 'FORGE', 'BRIDGE'),
                        help='probe exact packaged bytes before authorizing releaseManifest')
    args = parser.parse_args()
    probe(args.seed.resolve(), args.jar.resolve(), args.java.resolve(), args.players, args.candidate)
