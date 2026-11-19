#!/usr/bin/env python3
"""Disposable Fabric audit. Never launch in or copy worlds/config from an instance.

Inputs are read-only JARs and an already accepted EULA file. Output and fresh
server directories must not exist. All game traffic is loopback-only; IPC is a
private Unix socket. No production control API is used.
"""
import argparse
import hashlib
import json
import os
from pathlib import Path
import shutil
import socket
import subprocess
import tempfile
import time
import uuid


def digest(path):
    return hashlib.sha256(Path(path).read_bytes()).hexdigest()


def main():
    p = argparse.ArgumentParser()
    for name in ('server', 'launcher', 'bridge', 'java', 'eula', 'mc', 'output'):
        p.add_argument('--' + name, required=True)
    p.add_argument('--api', action='append', default=[])
    p.add_argument('--bridge-version', default='0.1.15')
    a = p.parse_args()
    output = Path(a.output).resolve()
    if output.exists():
        raise SystemExit('Refusing to overwrite evidence')
    if 'eula=true' not in Path(a.eula).read_text():
        raise SystemExit('Requires an already accepted test EULA')
    work = Path(tempfile.mkdtemp(prefix='mcs-fab-audit-'))
    work.chmod(0o700)
    shutil.copyfile(a.server, work / 'server.jar')
    shutil.copyfile(a.launcher, work / 'fabric-server-launch.jar')
    shutil.copyfile(a.eula, work / 'eula.txt')
    (work / 'mods').mkdir()
    shutil.copyfile(a.bridge, work / 'mods' / 'mcs-bridge.jar')
    for api in a.api:
        shutil.copyfile(api, work / 'mods' / Path(api).name)
    with socket.socket() as port:
        port.bind(('127.0.0.1', 0))
        game_port = port.getsockname()[1]
    (work / 'server.properties').write_text(
        f'server-ip=127.0.0.1\nserver-port={game_port}\nonline-mode=false\n'
        'view-distance=2\nsimulation-distance=2\nspawn-protection=0\n'
        'level-name=audit-world\nlevel-type=minecraft:flat\nmax-tick-time=60000\n'
        'enable-rcon=false\nenable-query=false\n')
    run_id = uuid.uuid4().hex
    env = {k: v for k, v in os.environ.items() if not k.startswith('MCS_BRIDGE_')}
    env.update(MCS_BRIDGE_SOCKET=str(work / 'bridge.sock'), MCS_BRIDGE_RUN_ID=run_id)
    evidence = {'mc': a.mc, 'workdir': str(work), 'bridge_sha256': digest(a.bridge),
                'server_sha256': digest(a.server), 'api_sha256': {Path(x).name: digest(x) for x in a.api},
                'java': subprocess.check_output([a.java, '-version'], stderr=subprocess.STDOUT, text=True),
                'frames': []}
    listener = socket.socket(socket.AF_UNIX)
    listener.bind(str(work / 'bridge.sock'))
    os.chmod(work / 'bridge.sock', 0o600)
    listener.listen(1)
    listener.settimeout(1)
    proc = None
    conn = None
    log = open(work / 'server.log', 'w')
    try:
        proc = subprocess.Popen([a.java, '-Xms256M', '-Xmx1200M', '-jar',
                                 'fabric-server-launch.jar', 'nogui'], cwd=work,
                                env=env, stdin=subprocess.PIPE, stdout=log,
                                stderr=subprocess.STDOUT, text=True)
        deadline = time.monotonic() + 180
        while conn is None:
            if proc.poll() is not None:
                raise AssertionError(f'server exited before hello: {proc.returncode}; see {work}/server.log')
            if time.monotonic() >= deadline:
                raise TimeoutError('server hello deadline exceeded')
            try:
                conn, _ = listener.accept()
            except TimeoutError:
                pass
        conn.settimeout(120)
        stream = conn.makefile('rb')

        def receive():
            line = stream.readline(1048578)
            assert line and len(line) <= 1048577, 'missing/oversized frame'
            frame = json.loads(line)
            evidence['frames'].append(frame)
            return frame

        def send(frame):
            conn.sendall(json.dumps(frame).encode() + b'\n')

        def until(predicate, seconds=120):
            deadline = time.monotonic() + seconds
            while time.monotonic() < deadline:
                frame = receive()
                if predicate(frame):
                    return frame
            raise AssertionError('frame deadline exceeded')

        hello = receive()
        assert hello['type'] == 'hello' and hello['mc_version'] == a.mc, hello
        assert hello['bridge_version'] == a.bridge_version, hello
        assert hello['loader_version'] == '0.20.1', hello
        caps = set(hello['capabilities'])
        assert {'telemetry', 'tick_metrics', 'players', 'dimensions', 'command', 'complete',
                'event_player_join', 'event_player_leave'} <= caps
        assert ('event_chat' in caps) == bool(a.api), caps
        send({'type': 'hello_ack', 'protocol': 1, 'run_id': run_id, 'telemetry_interval_ms': 1000})
        sample = until(lambda x: x.get('type') == 'telemetry' and x.get('sample_seconds', 0) >= 3)
        assert 0 < sample['tps'] <= 20 and sample['mspt'] >= 0, sample
        assert sample['online_players'] == 0 and sample['players'] == []
        assert {d['id'] for d in sample['dimensions']} == {
            'minecraft:overworld', 'minecraft:the_nether', 'minecraft:the_end'}
        assert all('loaded_chunks' in d and 'entities' in d for d in sample['dimensions'])
        for index, command in enumerate(('list', 'time set day')):
            send({'type': 'command', 'id': index, 'command': command})
            result = until(lambda x: x.get('id') == index)
            assert result['type'] == 'command_result' and result['success'], result
            assert result['callback_received'] and result['output'], result
        send({'type': 'command', 'id': 'unknown', 'command': 'mcs_audit_nonexistent_command'})
        rejected = until(lambda x: x.get('id') == 'unknown')
        assert rejected['type'] == 'command_result' and rejected['success'] is False, rejected
        assert rejected['callback_received'] is False and rejected['result'] == 0, rejected
        assert rejected['output'], rejected
        send({'type': 'complete', 'id': 'tab', 'buffer': 'time set d', 'cursor': 10})
        complete = until(lambda x: x.get('id') == 'tab')
        assert complete['type'] == 'complete_result' and complete['success'], complete
        assert any(s['text'] in ('day', 'minecraft:day') and s['start'] == 9 and s['end'] == 10
                   for s in complete['suggestions']), complete
        proc.stdin.write('stop\n')
        proc.stdin.flush()
        evidence['exit_code'] = proc.wait(timeout=90)
        assert evidence['exit_code'] == 0, evidence['exit_code']
        evidence['passed'] = True
    except BaseException as exc:
        evidence['passed'] = False
        evidence['failure'] = repr(exc)
        raise
    finally:
        if proc and proc.poll() is None:
            proc.kill()
            proc.wait(timeout=15)
        if conn:
            conn.close()
        listener.close()
        log.close()
        output.parent.mkdir(parents=True, exist_ok=True)
        output.write_text(json.dumps(evidence, indent=2) + '\n')
        print(json.dumps({k: v for k, v in evidence.items() if k != 'frames'}), flush=True)


if __name__ == '__main__':
    main()
