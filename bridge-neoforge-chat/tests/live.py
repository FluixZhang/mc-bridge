"""Run inside an isolated test container; use a fresh world and a preaccepted fixture EULA.
Usage: live.py LIBRARIES BRIDGE_JAR EULA JAVA [--player] (26.x player uses Fabric's test-only offline_player.py).
"""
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
import zipfile

def main():
    libs, jar, eula, java = map(Path, sys.argv[1:5])
    with zipfile.ZipFile(jar) as archive:
        manifest = archive.read('META-INF/MANIFEST.MF').decode('utf-8')
    version, = [line.removeprefix('Implementation-Version: ') for line in manifest.splitlines()
                if line.startswith('Implementation-Version: ')]
    player_test = '--player' in sys.argv
    args, = [*libs.glob('net/neoforged/neoforge/*/unix_args.txt'),
             *libs.glob('net/neoforged/forge/1.20.1-*/unix_args.txt')]
    loader_version = args.parent.name.removeprefix('1.20.1-')
    mc_version, = [line.removeprefix('--fml.mcVersion ') for line in args.read_text().splitlines()
                   if line.startswith('--fml.mcVersion ')]
    assert 'eula=true' in eula.read_text().splitlines()
    with tempfile.TemporaryDirectory(prefix='neo-say-') as tmp:
        root = Path(tmp)
        (root / 'libraries').symlink_to(libs)
        (root / 'mods').mkdir()
        shutil.copy(jar, root / 'mods')
        shutil.copy(eula, root / 'eula.txt')
        (root / 'server.properties').write_text('server-ip=127.0.0.1\nserver-port=25565\nonline-mode=false\nenforce-secure-profile=false\nnetwork-compression-threshold=-1\nview-distance=2\nsimulation-distance=2\nlevel-type=minecraft:flat\nspawn-protection=0\n')
        fixture = os.environ.get('CANCEL_FIXTURE')
        if fixture:
            assert player_test
            shutil.copyfile(fixture, root / 'mods/cancel-fixture.jar')
        if player_test:
            sys.path.insert(0, str(Path(__file__).resolve().parents[2] / 'bridge-fabric/tests'))
            from offline_player import Player, NAME, PLAYER_UUID
            (root / 'whitelist.json').write_text(json.dumps([{'uuid': str(PLAYER_UUID), 'name': NAME}]))
        sockpath = str(root / 'bridge.sock')
        run = 'neo-chat-probe'
        frames = []
        with socket.socket(socket.AF_UNIX) as listener:
            listener.bind(sockpath)
            listener.listen()
            listener.settimeout(90)
            proc = subprocess.Popen([java, '-Xmx700M', '-XX:ActiveProcessorCount=2', '@libraries/' + str(args.relative_to(libs)), 'nogui'], cwd=root, stdin=subprocess.PIPE, stdout=sys.stderr, env=os.environ | {'MCS_BRIDGE_SOCKET': sockpath, 'MCS_BRIDGE_RUN_ID': run})
            try:
                c, _ = listener.accept()
                c.settimeout(20)
                with c, c.makefile('rb') as f:

                    def until(pred):
                        deadline = time.monotonic() + 20
                        while time.monotonic() < deadline:
                            obj = json.loads(f.readline())
                            frames.append(obj)
                            if pred(obj):
                                return obj
                        raise TimeoutError(frames[-3:])

                    def send(**fields):
                        c.sendall(json.dumps(fields).encode() + b'\n')

                    def cmd(command):
                        send(type='command', id=command, command=command)
                        return until(lambda x: x.get('id') == command)

                    def stdin(text):
                        proc.stdin.write((text + '\n').encode())
                        proc.stdin.flush()
                    hello = until(lambda x: x.get('type') == 'hello')
                    assert (hello['loader'], hello['loader_version'], hello['mc_version']) == ('neoforge', loader_version, mc_version), hello
                    assert {'event_chat', 'event_server_chat'} <= set(hello['capabilities']) and hello['bridge_version'] == version, hello
                    send(type='hello_ack', protocol=1, run_id=run, telemetry_interval_ms=1000)
                    until(lambda x: x.get('type') == 'telemetry')
                    stdin('list')
                    stdin('me not-console-chat')
                    stdin('say physical-stdin')
                    until(lambda x: x.get('message') == 'physical-stdin')
                    assert cmd('say panel-ipc')['success']
                    until_chat = lambda: [x for x in frames if x.get('event') == 'chat']
                    if not any((x['message'] == 'panel-ipc' for x in until_chat())):
                        until(lambda x: x.get('message') == 'panel-ipc')
                    assert cmd('list')['success']
                    assert not cmd('not_a_real_command')['success']
                    if player_test:
                        with Player(25565, hello['mc_version']) as p:
                            assert cmd('op ' + NAME)['success']
                            if fixture:
                                p.command('say audit-denied')
                                p.expect_echo('audit-denial-ack', 'system')
                            p.chat('normal-player')
                            p.expect_echo('normal-player', 'public')
                            p.command('say player-say')
                            p.expect_echo('player-say')
                            p.command('tell ' + NAME + ' private-player')
                            p.expect_echo('private-player')
                            assert cmd('tell ' + NAME + ' private-console')['success']
                            p.expect_echo('private-console')
                            assert cmd('tellraw @a "general-system"')['success']
                            p.expect_echo('general-system', 'system')
                            stdin('say online-physical')
                            p.expect_echo('online-physical')
                            assert cmd('say welcome @a')['success']
                            p.expect_echo('welcome')
                        until(lambda x: x.get('event') == 'player_leave')
                    until(lambda x: x.get('type') == 'telemetry')
                    chats = until_chat()
                    expected = ['physical-stdin', 'panel-ipc'] + (['normal-player', 'player-say', 'online-physical', 'welcome ' + NAME] if player_test else [])
                    assert [x['message'] for x in chats] == expected, chats
                    assert all((x['source'] == 'server' and 'player' not in x for x in chats[:2] + chats[4:])), chats
                    assert all((x['player']['uuid'] == str(p.uuid) and x.get('source') != 'server' for x in chats[2:4])), chats
                    print(json.dumps({'hello': hello, 'chats': chats, 'player_test': player_test, 'downstream_cancel_test': bool(fixture), 'jar_sha256': hashlib.sha256(jar.read_bytes()).hexdigest()}, ensure_ascii=False), flush=True)
            finally:
                if proc.poll() is None:
                    proc.stdin.write(b'stop\n')
                    proc.stdin.flush()
                    try:
                        proc.wait(20)
                    except subprocess.TimeoutExpired:
                        proc.kill()
                        proc.wait()
if __name__ == '__main__':
    main()
