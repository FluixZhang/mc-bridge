#!/usr/bin/env python3
"""Test native public chat against a real loopback offline player. Provide a disposable,
pre-bootstrapped Fabric workdir (loader/*.jar incl intermediary, server.jar) + accepted test EULA.
Never use an instance dir. For the Node client, set NODE_PATH to test-only mineflayer modules.
"""
import argparse
import collections
import contextlib
import hashlib
from gameplay_audit import exercise
import json
import os
from pathlib import Path
import shutil
import socket
import subprocess
import tempfile
import time
import uuid


def main():
    p = argparse.ArgumentParser()
    for arg in ('fixture', 'mc', 'java', 'bridge', 'eula', 'out'):
        p.add_argument('--' + arg, required=True)
    p.add_argument('--loader-version', help='require this loader version in hello')
    p.add_argument('--gameplay', action='store_true')
    p.add_argument('--team-death', action='store_true', help='also prove a restricted team death is not forwarded')
    p.add_argument('--bridge-version', help='require an exact release identity in hello')
    a = p.parse_args()
    if a.team_death and not a.gameplay:
        p.error('--team-death requires --gameplay')
    if not __debug__:
        p.error('assertions must be enabled')
    fixture = Path(a.fixture).resolve()
    jar = Path(a.bridge).resolve()
    out = Path(a.out).resolve()
    if out.exists() or 'eula=true' not in Path(a.eula).read_text().splitlines():
        raise SystemExit('requires fresh evidence path and an accepted test EULA')
    with tempfile.TemporaryDirectory(prefix='leg-') as tmp, socket.socket(socket.AF_UNIX) as listener:
        work = Path(tmp)
        for name in ('libraries', '.fabric', 'versions', 'loader'):
            if (fixture / name).is_dir():
                shutil.copytree(fixture / name, work / name)
        shutil.copyfile(fixture / 'server.jar', work / 'server.jar')
        (work / 'mods').mkdir()
        shutil.copyfile(jar, work / 'mods/bridge.jar')
        shutil.copyfile(a.eula, work / 'eula.txt')
        with socket.socket() as s:
            s.bind(('127.0.0.1', 0))
            port = s.getsockname()[1]
        (work / 'server.properties').write_text(f'server-ip=127.0.0.1\nserver-port={port}\nonline-mode=false\nenforce-secure-profile=false\nview-distance=2\nsimulation-distance=2\nlevel-type=minecraft:flat\ngenerate-structures=false\nspawn-protection=0\nenable-rcon=false\nenable-query=false\n')
        # Permit the real player to exercise /say (operator-only) without an offline profile lookup.
        actor = uuid.UUID(bytes=hashlib.md5(b'OfflinePlayer:AuditPlayer').digest(), version=3)
        (work / 'ops.json').write_text(json.dumps([{'uuid':str(actor), 'name':'AuditPlayer', 'level':4, 'bypassesPlayerLimit':False}]))
        addr = str(work / 'ipc')
        listener.bind(addr)
        listener.listen(1)
        listener.settimeout(1)
        run_id = uuid.uuid4().hex
        evidence = {'mc': a.mc, 'bridge_sha256': hashlib.sha256(jar.read_bytes()).hexdigest()}
        with out.with_suffix('.log').open('x') as log, subprocess.Popen([a.java, '-Xmx1000m', '-XX:ActiveProcessorCount=2', '-cp', 'loader/*', 'net.fabricmc.loader.impl.launch.server.FabricServerLauncher', 'nogui'], cwd=work, stdin=subprocess.PIPE, text=True, stdout=log, stderr=subprocess.STDOUT, env={**os.environ, 'MCS_BRIDGE_RUN_ID': run_id, 'MCS_BRIDGE_SOCKET': addr}) as server:
            evidence['server_sha256'] = hashlib.sha256((work / 'server.jar').read_bytes()).hexdigest()
            evidence['java'] = subprocess.check_output([a.java, '-version'], stderr=subprocess.STDOUT, text=True)
            bot = None
            try:
                deadline = time.monotonic() + 180
                while server.poll() is None and time.monotonic() < deadline:
                    try:
                        conn, _ = listener.accept()
                        break
                    except TimeoutError:
                        pass
                else:
                    raise AssertionError('no hello')
                with conn, conn.makefile('rb') as stream:
                    conn.settimeout(90)
                    recv = lambda: json.loads(stream.readline(1048577))
                    send = lambda f: conn.sendall(json.dumps(f).encode() + b'\n')
                    hello = recv()
                    evidence['hello'] = hello
                    assert hello['mc_version'] == a.mc and {'event_chat', 'event_server_chat'} <= set(hello['capabilities']), hello
                    if a.loader_version:
                        assert hello['loader_version'] == a.loader_version, hello
                    if a.bridge_version:
                        assert hello['bridge_version'] == a.bridge_version, hello
                    send({'type':'hello_ack','protocol':1,'run_id':run_id,'telemetry_interval_ms':1000})
                    while recv()['type'] != 'telemetry':
                        pass
                    send({'type':'command','id':'list','command':'list'})
                    while (result := recv()).get('id') != 'list':
                        pass
                    evidence['list'] = result
                    assert result.get('success') and result.get('callback_received'), result
                    for key, cursor in [('complete', 10), ('fraction', 1.5), ('overflow', 4294967296)]:
                        send({'type': 'complete', 'buffer': 'time set d', 'cursor': cursor, 'id': key})
                        while (result := recv()).get('id') != key:
                            pass
                        assert result['type'] == 'complete_result' and result['success'] == (key == 'complete'), result
                        if key == 'complete':
                            assert any(s['text'] in ('day', 'minecraft:day') and (s['start'], s['end']) == (9, 10)
                                       for s in result['suggestions']), result
                        evidence[key] = result
                    if a.gameplay:
                        assert {'event_player_death', 'event_player_advancement'} <= set(hello['capabilities']), hello
                        frames = evidence['gameplay_frames'] = []
                        def until(predicate, seconds=30):
                            deadline = time.monotonic() + seconds
                            while time.monotonic() < deadline:
                                conn.settimeout(max(.1, deadline - time.monotonic()))
                                f = recv()
                                frames.append(f)
                                if predicate(f):
                                    return f
                            raise TimeoutError('gameplay frame deadline')

                        @contextlib.contextmanager
                        def connect(name):
                            ready = work / (name + '.ready')
                            child = subprocess.Popen(['node', str(Path(__file__).with_name('legacy_client.cjs').resolve()),
                                                      str(port), a.mc, name, str(ready)], stdin=subprocess.PIPE, stdout=log, stderr=subprocess.STDOUT)
                            try:
                                deadline = time.monotonic() + 30
                                while not ready.exists():
                                    assert child.poll() is None and time.monotonic() < deadline, "player failed to spawn"
                                    time.sleep(.05)
                                yield
                                child.stdin.close()
                                assert child.wait(timeout=10) == 0
                            finally:
                                if child.poll() is None:
                                    child.kill()
                                    child.wait()
                        exercise(a.mc, connect, send, until, frames, team_death=a.team_death)
                        conn.settimeout(90)
                    bot = subprocess.Popen(['node', str(Path(__file__).with_name('legacy_client.cjs').resolve()), str(port), a.mc], stdout=log, stderr=subprocess.STDOUT)
                    events = []
                    deadline = time.monotonic() + 60
                    while time.monotonic() < deadline:
                        f = recv()
                        if f['type'] == 'event':
                            events.append(f)
                            if f['event'] == 'player_join' and f['player']['name'] == 'AuditPlayer':
                                server.stdin.write('say hello @a\nme audit-not-say\ntellraw @a "audit-not-chat"\n')
                                server.stdin.flush()
                                send({'type':'command','id':'panel-say','command':'say audit-panel @a'})
                        elif f['type'] == 'telemetry' and f.get('online_players') == 1:
                            actor, = f['players']
                            assert actor['name'] == 'AuditPlayer' and type(actor.get('ping')) is int and actor['ping'] >= 0, actor
                            assert actor['dimension'] == 'minecraft:overworld', actor
                            assert f['tps'] > 0 and f['mspt'] > 0, f
                            assert any(d['id'] == actor['dimension'] and d['players'] == 1
                                       and d['entities'] > 0 and d['loaded_chunks'] > 0 for d in f['dimensions']), f
                            evidence['occupied'] = f
                        elif f.get('id') == 'panel-say':
                            evidence['panel_command'] = f
                        if bot.poll() is not None and any(e['event']=='player_leave' for e in events):
                            break
                    assert bot.wait(timeout=2) == 0, 'real player/whisper confirmation failed'
                    evidence['events'] = events
                    chats = [e for e in events if e['event']=='chat']
                    assert collections.Counter(e['message'] for e in chats) == {'audit-public':1, 'audit-action':1, 'audit-player-say':1, 'hello AuditPlayer':1, 'audit-panel AuditPlayer':1, 'audit-end':1}, chats
                    assert evidence['panel_command']['success'] and 'occupied' in evidence
                    for e in chats:
                        if e['message'] in ('hello AuditPlayer', 'audit-panel AuditPlayer'):
                            assert e.get('source') == 'server' and 'player' not in e, e
                        else:
                            assert e['player']['name'] == 'AuditPlayer' and 'source' not in e, e
                server.stdin.write('stop\n')
                server.stdin.flush()
                assert server.wait(timeout=60) == 0
                evidence['passed'] = True
            finally:
                if bot and bot.poll() is None:
                    bot.kill()
                    bot.wait()
                if server.poll() is None:
                    server.kill()
                out.write_text(json.dumps(evidence, indent=2) + '\n')


if __name__ == '__main__':
    main()
