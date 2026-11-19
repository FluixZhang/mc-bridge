#!/usr/bin/env python3
"""Run inside approved isolated Compose service. Requires compiled EventProbe and Java 17+."""
import json
import os
from pathlib import Path
import select
import socket
import subprocess
import sys
import time

JAVA = os.environ.get('JAVA', '/opt/java/bin/java')
CP = os.environ['EVENT_PROBE_CP']
FAMILIES = {'chat', 'player_join', 'player_leave', 'player_death', 'player_advancement'}


def receive(stream):
    line = stream.readline()
    assert line, 'unexpected EOF'
    return json.loads(line)


def quiet(connection):
    assert not select.select([connection], [], [], 0.25)[0], 'unexpected pre-ACK/replayed frame'


def run(mode):
    print('RUN ' + mode, flush=True)
    path = Path('/scratch/' + mode + '.sock')
    path.unlink(missing_ok=True)
    listener = socket.socket(socket.AF_UNIX)
    listener.bind(str(path))
    listener.listen(2)
    listener.settimeout(10)
    java = os.environ.get('JAVA_LEGACY', JAVA) if mode == 'legacy' else JAVA
    probe = 'LegacyEventProbe' if mode == 'legacy' else 'EventProbe'
    process = subprocess.Popen([java, '-cp', CP, probe, mode], stdin=subprocess.PIPE,
                               stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True,
                               env={**os.environ, 'MCS_BRIDGE_SOCKET': str(path),
                                    'MCS_BRIDGE_RUN_ID': 'event-contract-test'})
    def emit(marker):
        process.stdin.write(marker + '\n')
        process.stdin.flush()
        time.sleep(0.1)
    def ack(connection):
        connection.sendall(b'{"type":"hello_ack","protocol":1,"run_id":"event-contract-test","telemetry_interval_ms":100}\n')
        time.sleep(0.15)
    def batch(stream, marker):
        events = [receive(stream) for _ in FAMILIES]
        assert {event['event'] for event in events} == FAMILIES
        for event in events:
            assert event['type'] == 'event'
            assert abs(event['timestamp'] - int(time.time() * 1000)) < 10000
            assert event['player']['name'] == 'Alex'
            assert event['player']['uuid'] == '00000000-0000-0000-0000-000000000001'
            assert event['player']['y'] == 64
            assert 'x' not in event['player'] and 'z' not in event['player']
            if event['event'] in {'chat', 'player_death'}:
                assert event['message'] == marker + '\n"UTF-8: 你好😃"'
            if event['event'] == 'player_advancement':
                assert event['advancement_id'] == 'minecraft:story/mine_stone'
                assert event['title'] == marker
        return events
    try:
        connection, _ = listener.accept()
        connection.settimeout(5)
        stream = connection.makefile('rb')
        hello = receive(stream)
        assert hello['bridge_version'] == '0.1.14' and hello['protocol'] == 1
        assert {'events', *('event_' + family for family in FAMILIES)} <= set(hello['capabilities'])
        emit('before-ack')
        quiet(connection)
        ack(connection)
        quiet(connection)
        emit('first-session')
        first = batch(stream, 'first-session')
        quiet(connection)
        connection.sendall(b'{"id":"response-after-events","type":"command","command":"list"}\n')
        assert receive(stream) == {'id': 'response-after-events', 'type': 'command_result'}
        stream.close()
        connection.close()
        connection, _ = listener.accept()
        connection.settimeout(5)
        stream = connection.makefile('rb')
        assert receive(stream) == hello, 'reconnect identity/capability drift'
        emit('reconnect-before-ack')
        quiet(connection)
        ack(connection)
        quiet(connection)
        emit('replacement-session')
        second = batch(stream, 'replacement-session')
        quiet(connection)
        stream.close()
        connection.close()
        process.stdin.close()
        assert process.wait(timeout=5) == 0, process.stderr.read()
        return {'mode': mode, 'first_session_events': len(first), 'replacement_session_events': len(second),
                'pre_ack_dropped': True, 'no_replay': True, 'commands_coexist': True,
                'utf8_json_escaping': True, 'capabilities': hello['capabilities']}
    finally:
        if process.poll() is None:
            process.kill()
            process.wait(timeout=5)
        diagnostics = process.stderr.read()
        if diagnostics:
            print(mode + ': ' + diagnostics, file=sys.stderr)
        listener.close()
        path.unlink(missing_ok=True)


if __name__ == '__main__':
    subprocess.run([JAVA, '-cp', CP, 'EventProbe'], check=True)
    evidence = [run(mode) for mode in ('modern', 'legacy')]
    Path('/scratch/events-evidence.json').write_text(json.dumps(evidence, indent=2) + '\n')
    print(json.dumps(evidence, indent=2))
