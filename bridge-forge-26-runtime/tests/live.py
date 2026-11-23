"""Exact pair smoke test: live.py INSTALL BRIDGE_JAR PREACCEPTED_EULA JAVA25."""
import argparse
import contextlib
import hashlib
import json
import os
from pathlib import Path
import shutil
import socket
import subprocess
import sys
import tempfile
import time
import tomllib
import zipfile

sys.dont_write_bytecode = True
sys.path.insert(0, str(Path(__file__).resolve().parents[2] / 'tests'))
sys.path.insert(0, str(Path(__file__).resolve().parents[2] / 'bridge-fabric/tests'))
from parity_smoke import exercise as parity
from gameplay_audit import exercise
from offline_player import NAME, Player, offline_uuid


def probe(seed, jar, eula, java, candidate=None):
    digest = hashlib.sha256(jar.read_bytes()).hexdigest()
    if candidate:
        mc, loader, bridge_version = candidate
        with zipfile.ZipFile(jar) as archive:
            descriptor = tomllib.loads(archive.read('META-INF/mods.toml').decode())
        assert descriptor['mods'][0]['version'] == bridge_version
        deps = {r['modId']: r['versionRange'] for r in descriptor['dependencies']['mcs_bridge']}
        assert deps['minecraft'] == f'[{mc}]'
        span = deps['forge']
        assert span.startswith('[') and span.endswith(']')
        ends = [tuple(map(int, v.split('.'))) for v in span[1:-1].split(',')]
        assert 1 <= len(ends) <= 2 and ends[0] <= tuple(map(int, loader.split('.'))) <= ends[-1]
    else:
        manifest = json.loads((jar.parent / 'manifest.json').read_text())
        assert manifest['sha256'] == digest
        bridge_version = manifest['bridge_version']
        mc, = manifest['mc_versions']
        loader, = manifest['loader_versions']
    assert [line.strip() for line in eula.read_text().splitlines()
            if line.strip() and not line.lstrip().startswith(('#', '!'))] == ['eula=true']
    with tempfile.TemporaryDirectory(prefix='forge26-smoke-') as tmp:
        root = Path(tmp)
        (root / 'libraries').symlink_to(seed / 'libraries')
        shim = f'forge-{mc}-{loader}-shim.jar'
        shutil.copyfile(seed / shim, root / shim)
        shutil.copyfile(eula, root / 'eula.txt')
        (root / 'mods').mkdir()
        names = (NAME, "QuietAudit", "PublicAudit", "TeamAudit")
        (root / "whitelist.json").write_text(json.dumps([{"name": n, "uuid": str(offline_uuid(n))} for n in names]))
        shutil.copy(jar, root / 'mods')
        with socket.socket() as reserve:
            reserve.bind(('127.0.0.1', 0))
            port = reserve.getsockname()[1]
        # The protocol-only players don't simulate gravity. Don't let a random
        # spawn above a hole get a fixture kicked before the real /kill check.
        (root / 'server.properties').write_text(
            f'server-ip=127.0.0.1\nserver-port={port}\nonline-mode=false\n'
            'enforce-secure-profile=false\nnetwork-compression-threshold=-1\nallow-flight=true\n'
            'view-distance=2\nsimulation-distance=2\nlevel-type=minecraft:flat\n')
        with socket.socket(socket.AF_UNIX) as listener:
            path = str(root / 'socket')
            listener.bind(path)
            listener.listen()
            listener.settimeout(1)
            proc = subprocess.Popen([java, '-Xmx700M', '-XX:ActiveProcessorCount=2',
                f'@libraries/net/minecraftforge/forge/{mc}-{loader}/unix_args.txt', 'nogui'],
                cwd=root, stdin=subprocess.PIPE, stdout=sys.stderr, text=True, env=os.environ | {
                'MCS_BRIDGE_SOCKET': path, 'MCS_BRIDGE_RUN_ID': 'forge26-smoke'})
            try:
                deadline = time.monotonic() + 150
                while proc.poll() is None and time.monotonic() < deadline:
                    try:
                        conn, _ = listener.accept()
                        break
                    except socket.timeout:
                        continue
                else:
                    raise RuntimeError('server did not connect')
                with conn, conn.makefile('rb') as frames:
                    conn.settimeout(30)
                    events = []
                    def until(test):
                        deadline = time.monotonic() + 30
                        while time.monotonic() < deadline:
                            obj = json.loads(frames.readline())
                            if obj.get('type') == 'event':
                                events.append(obj)
                            if test(obj):
                                return obj
                        raise TimeoutError(events[-3:])
                    def send(fields):
                        conn.sendall(json.dumps(fields).encode() + b'\n')
                    def command(text):
                        send(dict(type='command', id=text, command=text))
                        return until(lambda f: f.get('id') == text)
                    hello = until(lambda f: f['type'] == 'hello')
                    assert (hello['loader'], hello['mc_version'], hello['loader_version'], hello['bridge_version']) == ('forge', mc, loader, bridge_version), hello
                    send(dict(type='hello_ack', protocol=1, run_id='forge26-smoke', telemetry_interval_ms=1000))
                    until(lambda f: f['type'] == 'telemetry' and f.get('dimensions'))
                    send(dict(type='complete', id='c', buffer='sa', cursor=2))
                    assert 'say' in [s['text'] for s in until(lambda f: f.get('id') == 'c')['suggestions']]
                    proc.stdin.write('me excluded\nsay physical\n')
                    proc.stdin.flush()
                    until(lambda f: f.get('message') == 'physical')
                    assert command('say panel')['success']
                    with Player(port, mc) as p:
                        assert command('op ' + NAME)['success']
                        p.chat('public')
                        p.expect_echo('public', 'public')
                        p.command('say player-say')
                        p.expect_echo('player-say')
                        p.command('tell ' + NAME + ' private')
                        p.expect_echo('private')
                        assert command('say online @a')['success']
                        p.expect_echo('online')
                    until(lambda f: f.get('event') == 'player_leave')
                    chats = [e for e in events if e.get('event') == 'chat']
                    assert [e['message'] for e in chats] == ['physical', 'panel', 'public', 'player-say', 'online ' + NAME], chats
                    assert all(e.get('source') == 'server' and 'player' not in e for e in chats[:2] + chats[4:])
                    assert all(e['player']['uuid'] == str(p.uuid) and 'source' not in e for e in chats[2:4])
                    exercise(mc, lambda name: Player(port, mc, name), send, until, events, team_death=True)
                # Negotiate a second IPC session in the same disposable game. Exercise
                # shared command/completion/telemetry parity without another server JVM.
                report = {'frames': []}
                listener.settimeout(15)
                second, _ = listener.accept()
                with second:
                    expect = dict(type='hello', protocol=1, run_id='forge26-smoke', loader='forge',
                                  mc_version=mc, loader_version=loader, bridge_version=bridge_version)
                    parity(second, proc, expect, report, port)
                result = {'hello': hello, 'events': events, 'parity': report, 'sha256': digest}
            finally:
                if proc.poll() is None:
                    with contextlib.suppress(BrokenPipeError):
                        proc.stdin.write('stop\n')
                        proc.stdin.flush()
                    try:
                        proc.wait(timeout=30)
                    except subprocess.TimeoutExpired:
                        proc.kill()
                        proc.wait()

            assert proc.returncode == 0, proc.returncode
            print(json.dumps(result | {'exit_code': proc.returncode}))


if __name__ == '__main__':
    if not __debug__:
        sys.exit('assertions required; do not run with -O')
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ('seed', 'jar', 'eula', 'java'):
        parser.add_argument(name, type=Path)
    parser.add_argument('--candidate', nargs=3, metavar=('MC', 'FORGE', 'BRIDGE'))
    args = parser.parse_args()
    probe(args.seed.resolve(), args.jar.resolve(), args.eula.resolve(), args.java.resolve(), args.candidate)
