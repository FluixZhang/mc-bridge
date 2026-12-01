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

from gameplay_audit import exercise
from offline_player import NAME, PLAYER_UUID, Player, offline_uuid


def digest(path):
    return hashlib.sha256(Path(path).read_bytes()).hexdigest()


def main():
    p = argparse.ArgumentParser()
    for name in ('server', 'bridge', 'java', 'eula', 'mc', 'output'):
        p.add_argument('--' + name, required=True)
    boot = p.add_mutually_exclusive_group(required=True)
    boot.add_argument('--launcher', help='installed server launcher JAR')
    boot.add_argument('--loader-dir', type=Path, help='flat directory of exact Fabric server profile classpath JARs')
    p.add_argument('--api', action='append', default=[], help='compatibility co-mod only')
    p.add_argument('--libraries', type=Path, help='installed launcher library tree from test fixture; --launcher must be its .fabric/server loader JAR')
    p.add_argument('--delivery-veto-mod', type=Path, help='test-only private delivery HEAD cancellation fixture')
    p.add_argument('--moderation-mod', type=Path, help='test-only co-mod that rejects audit-denied and replies audit-filter-blocked')
    p.add_argument('--gameplay', action='store_true', help='exercise public/suppressed deaths and advancements')
    p.add_argument('--player', action='store_true', help='26.x offline player, public chat and privacy assertions')
    p.add_argument('--loader-version', default='0.20.1')
    p.add_argument('--bridge-version', default='0.1.18')
    a = p.parse_args()
    output = Path(a.output).resolve()
    if output.exists():
        raise SystemExit('Refusing to overwrite evidence')
    if not __debug__:
        raise SystemExit('Run without -O: audit assertions must be enabled')
    if (a.moderation_mod or a.delivery_veto_mod) and not a.player:
        p.error('veto fixtures require --player')
    if 'eula=true' not in {line.strip() for line in Path(a.eula).read_text().splitlines()}:
        raise SystemExit('Requires an already accepted test EULA')
    work = Path(tempfile.mkdtemp(prefix='mcs-fab-audit-'))
    work.chmod(0o700)
    shutil.copyfile(a.server, work / 'server.jar')
    if a.loader_dir and a.libraries:
        p.error('--libraries requires --launcher')
    launcher = Path('fabric-server-launch.jar')
    if a.libraries:
        launcher = Path('.fabric/server') / Path(a.launcher).name
        (work / launcher.parent).mkdir(parents=True)
        shutil.copytree(a.libraries, work / 'libraries')
    if a.loader_dir:
        (work / 'loader').mkdir()
        for dep in a.loader_dir.glob('*.jar'):
            shutil.copyfile(dep, work / 'loader' / dep.name)
        boot_args = ['-cp', 'loader/*', 'net.fabricmc.loader.impl.launch.server.FabricServerLauncher']
    else:
        shutil.copyfile(a.launcher, work / launcher)
        boot_args = ['-jar', str(launcher)]
    shutil.copyfile(a.eula, work / 'eula.txt')
    names = [NAME, 'QuietAudit', 'PublicAudit', 'TeamAudit'] if a.gameplay else [NAME]
    (work / 'whitelist.json').write_text(json.dumps([
        {'name': name, 'uuid': str(offline_uuid(name))} for name in names
    ]))
    (work / 'mods').mkdir()
    shutil.copyfile(a.bridge, work / 'mods' / 'mcs-bridge.jar')
    if a.delivery_veto_mod:
        shutil.copyfile(a.delivery_veto_mod, work / 'mods' / a.delivery_veto_mod.name)
    if a.moderation_mod:
        shutil.copyfile(a.moderation_mod, work / 'mods' / a.moderation_mod.name)
    for api in a.api:
        shutil.copyfile(api, work / 'mods' / Path(api).name)
    with socket.socket() as port:
        port.bind(('127.0.0.1', 0))
        game_port = port.getsockname()[1]
    (work / 'server.properties').write_text(
        f'server-ip=127.0.0.1\nserver-port={game_port}\nonline-mode=false\n'
        'view-distance=2\nsimulation-distance=2\nspawn-protection=0\n'
        'level-name=audit-world\nlevel-type=minecraft:flat\nmax-tick-time=60000\n'
        'network-compression-threshold=-1\nenforce-secure-profile=false\n'
        'enable-rcon=false\nenable-query=false\n')
    run_id = uuid.uuid4().hex
    env = {k: v for k, v in os.environ.items() if not k.startswith('MCS_BRIDGE_')}
    env.update(MCS_BRIDGE_SOCKET=str(work / 'bridge.sock'), MCS_BRIDGE_RUN_ID=run_id)
    evidence = {'mc': a.mc, 'workdir': str(work), 'bridge_sha256': digest(a.bridge),
                'delivery_veto_sha256': digest(a.delivery_veto_mod) if a.delivery_veto_mod else None,
                'moderation_sha256': digest(a.moderation_mod) if a.moderation_mod else None,
                'loader_sha256': {p.name: digest(p) for p in (work / 'loader').glob('*.jar')},
                'launcher_sha256': digest(a.launcher) if a.launcher else None, 'server_sha256': digest(a.server), 'api_sha256': {Path(x).name: digest(x) for x in a.api},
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
        proc = subprocess.Popen([a.java, '-Xms256M', '-Xmx1200M', *boot_args, 'nogui'], cwd=work,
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
                conn.settimeout(max(.1, deadline - time.monotonic()))
                frame = receive()
                if predicate(frame):
                    return frame
            raise AssertionError('frame deadline exceeded')

        hello = receive()
        assert hello['type'] == 'hello' and hello['mc_version'] == a.mc, hello
        assert hello['bridge_version'] == a.bridge_version, hello
        assert hello['loader_version'] == a.loader_version, hello
        caps = set(hello['capabilities'])
        assert {'telemetry', 'tick_metrics', 'players', 'dimensions', 'command', 'complete',
                'event_player_join', 'event_player_leave'} <= caps
        assert {'event_chat', 'event_server_chat', 'events'} <= caps, caps
        send({'type': 'hello_ack', 'protocol': 1, 'run_id': run_id, 'telemetry_interval_ms': 1000})
        sample = until(lambda x: x.get('type') == 'telemetry' and x.get('sample_seconds', 0) >= 3)
        assert 0 < sample['tps'] <= 20 and sample['mspt'] >= 0, sample
        assert sample['online_players'] == 0 and sample['players'] == []
        assert {d['id'] for d in sample['dimensions']} == {
            'minecraft:overworld', 'minecraft:the_nether', 'minecraft:the_end'}
        assert all('loaded_chunks' in d and 'entities' in d for d in sample['dimensions'])
        dims_before = {d['id']: d['loaded_chunks'] for d in sample['dimensions']}
        assert dims_before['minecraft:overworld'] < 1000, sample
        assert dims_before['minecraft:the_nether'] == 0 and dims_before['minecraft:the_end'] == 0, sample
        send({'type': 'command', 'id': 'nether-forceload', 'command': 'execute in minecraft:the_nether run forceload add 0 0'})
        nf = until(lambda x: x.get('id') == 'nether-forceload')
        assert nf['type'] == 'command_result' and nf['success'], nf
        nether_sample = until(lambda x: x.get('type') == 'telemetry' and any(
            d['id'] == 'minecraft:the_nether' and d.get('loaded_chunks', 0) > 0 for d in x.get('dimensions', [])), 15)
        dims_nether = {d['id']: d['loaded_chunks'] for d in nether_sample['dimensions']}
        assert 0 < dims_nether['minecraft:the_nether'] <= 25, nether_sample
        assert dims_nether['minecraft:the_end'] == 0, nether_sample
        send({'type': 'command', 'id': 'nether-unforceload', 'command': 'execute in minecraft:the_nether run forceload remove 0 0'})
        nu = until(lambda x: x.get('id') == 'nether-unforceload')
        assert nu['type'] == 'command_result' and nu['success'], nu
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
        if a.gameplay:
            assert {'event_player_death', 'event_player_advancement'} <= caps, caps
            exercise(a.mc, lambda name: Player(game_port, a.mc, name), send, until, evidence['frames'], team_death=True)
        if a.player:
            public = 'Native public chat ✨ ' + run_id[:8]
            private = 'private-' + run_id[:8]
            system = 'hello ' + NAME
            with Player(game_port, a.mc) as player:
                actor = until(lambda x: x.get('event') == 'player_join', 12)['player']
                assert actor['name'] == NAME and actor['uuid'] == str(PLAYER_UUID), actor
                occupied = until(lambda x: x.get('online_players') == 1, 12)
                actor_ping = occupied['players'][0].get('ping')
                assert type(actor_ping) is int and actor_ping >= 0, occupied
                assert occupied['players'][0]['name'] == NAME, occupied
                if a.moderation_mod:
                    player.chat('audit-denied')
                    evidence['filter_ack_packet'] = player.expect_echo('audit-filter-blocked', 'system')
                player.chat(public)
                observed = until(lambda x: x.get('event') == 'chat', 12)
                assert observed['message'] == public and observed['player']['uuid'] == actor['uuid'], observed
                assert observed['player']['name'] == NAME, observed
                evidence['public_echo_packet'] = player.expect_echo(public, 'public')
                send({'type': 'command', 'id': 'op', 'command': 'op ' + NAME})
                assert until(lambda x: x.get('id') == 'op')['success']
                public_messages = [public]
                for cmd in ('me', 'say'):
                    marker = f'{cmd}-' + run_id[:8]
                    player.command(cmd + ' ' + marker)
                    evidence[cmd + '_echo_packet'] = player.expect_echo(marker)
                    public_event = until(lambda x: x.get('event') == 'chat', 12)
                    assert public_event['message'] == marker and public_event['player']['uuid'] == actor['uuid'], public_event
                    public_messages.append(marker)
                player.command(f'tell {NAME} {private}')
                evidence['private_echo_packet'] = player.expect_echo(private)
                for index, command in enumerate(('team add audit', 'team join audit ' + NAME)):
                    request_id = f'team-{index}'
                    send({'type': 'command', 'id': request_id, 'command': command})
                    assert until(lambda x: x.get('id') == request_id)['success']
                team_only = 'team-private-' + run_id[:8]
                player.command('teammsg ' + team_only)
                evidence['team_echo_packet'] = player.expect_echo(team_only)
                for command, marker in [('me', 'console-action'), ('tellraw @a', '"console-system"')]:
                    proc.stdin.write(f'{command} {marker}\n')
                    proc.stdin.flush()
                    evidence[marker.strip('"') + '_packet'] = player.expect_echo(marker.strip('"'), 'system' if command.startswith('tellraw') else 'disguised')
                if a.delivery_veto_mod:
                    proc.stdin.write('say veto-stdin\n')
                    proc.stdin.flush()
                    evidence['veto_stdin_ack'] = player.expect_echo('blocked-veto-stdin', 'system')
                    send({'type': 'command', 'id': 'veto-ipc', 'command': 'say veto-ipc'})
                    assert until(lambda x: x.get('id') == 'veto-ipc')['success']
                    evidence['veto_ipc_ack'] = player.expect_echo('blocked-veto-ipc', 'system')
                proc.stdin.write('say hello @a\n')
                proc.stdin.flush()
                evidence['console_echo_packet'] = player.expect_echo('hello ', expanded_player=NAME)
                panel = 'panel-' + run_id[:8]
                send({'type': 'command', 'id': 'panel-say', 'command': 'say ' + panel + ' @a'})
                assert until(lambda x: x.get('id') == 'panel-say')['success']
                evidence['panel_echo_packet'] = player.expect_echo(panel, expanded_player=NAME)
                panel += ' ' + NAME
            until(lambda x: x.get('event') == 'player_leave' and x['player']['uuid'] == actor['uuid'], 12)
            until(lambda x: x.get('online_players') == 0, 12)
            chats = [x['message'] for x in evidence['frames'] if x.get('event') == 'chat']
            assert chats == public_messages + [system, panel], chats
            for event in (x for x in evidence['frames'] if x.get('event') == 'chat'):
                if event['message'] in (system, panel):
                    assert event.get('source') == 'server' and 'player' not in event, event
                else:
                    assert event['player']['uuid'] == actor['uuid'] and 'source' not in event, event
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
        with output.open('x') as out:
            out.write(json.dumps(evidence, indent=2) + '\n')
        print(json.dumps({k: v for k, v in evidence.items() if k != 'frames'}), flush=True)


if __name__ == '__main__':
    main()
