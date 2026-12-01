#!/usr/bin/env python3
"""Fast dedicated-server smoke for ONE explicitly selected installed test combination."""
import argparse
import hashlib
import json
import math
import os
from pathlib import Path
import re
import shutil
import socket
import subprocess
import sys
import tempfile
import time
import uuid


WORLD = 'minecraft:overworld'
CAPS = {'telemetry', 'tick_metrics', 'players', 'dimensions', 'command', 'complete',
        'events', 'event_chat', 'event_server_chat'}


def integer(x, minimum=0):
    return type(x) is int and x >= minimum


def telemetry(s, received, actor=None, nether_forceloaded=False):
    assert s['type'] == 'telemetry', s
    assert integer(s['timestamp'], 1) and abs(received-s['timestamp']) < 3000, s
    assert integer(s['sample_ticks'], 2) and s['sample_seconds'] >= 3, s
    assert all(type(s[k]) in (int, float) and math.isfinite(s[k]) and s[k] > 0
               for k in ('tps', 'mspt', 'sample_seconds')), s
    measured = min(20, (s['sample_ticks'] - 1) / s['sample_seconds'])
    assert math.isclose(s['tps'], measured, rel_tol=.01) and s['tps'] <= 20, s
    assert all(integer(s[k], 1) for k in ('jvm_heap_used', 'jvm_heap_committed', 'jvm_heap_max',
                                          'jvm_nonheap_used', 'jvm_threads', 'jvm_uptime_ms')), s
    assert s['jvm_heap_used'] <= s['jvm_heap_committed'] <= s['jvm_heap_max'], s
    count = int(actor is not None)
    assert integer(s['online_players']) and s['online_players'] == count, s
    assert isinstance(s['players'], list) and len(s['players']) == count, s
    if actor:
        p, = s['players']
        assert all(p[k] == v for k,v in actor.items()), p
        assert p['dimension'] == WORLD and integer(p['ping']), p
        assert all(type(p[k]) in (int, float) and math.isfinite(p[k]) for k in ('x','y','z')), p
    assert all(s[k] is False for k in ('players_truncated', 'dimensions_truncated', 'entity_scan_truncated')), s
    dims = s['dimensions']
    assert len(dims) == 3 and {d['id'] for d in dims} == {WORLD, 'minecraft:the_nether', 'minecraft:the_end'}, dims
    for d in dims:
        assert integer(d['loaded_chunks']) and integer(d['entities']), d
        assert d['entities_truncated'] is False and integer(d['players']) and d['players'] == (count if d['id'] == WORLD else 0), d
        if d['id'] == WORLD:
            assert 0 < d['loaded_chunks'] < 1000 and d['entities'] > 0, d
        elif d['id'] == 'minecraft:the_nether':
            if nether_forceloaded:
                # One forceloaded chunk produces a small ticking neighborhood (e.g. 9),
                # never 0 and never hundreds of non-FULL proto-chunk holders.
                assert 0 < d['loaded_chunks'] <= 25, d
            else:
                assert d['loaded_chunks'] == 0, d
        elif d['id'] == 'minecraft:the_end':
            assert d['loaded_chunks'] == 0, d


def exercise(conn, proc, expect, report, player_port):
    frames = report['frames']
    with conn.makefile('rb') as stream:
        def until(predicate, seconds=15):
            deadline = time.monotonic() + seconds
            while time.monotonic() < deadline:
                conn.settimeout(max(.01, deadline-time.monotonic()))
                line = stream.readline(1048578)
                assert len(line) <= 1048577 and line.endswith(b'\n'), 'EOF or oversized frame'
                frame = json.loads(line)
                frames.append(frame)
                if predicate(frame):
                    return frame
            raise TimeoutError('frame deadline exceeded')

        def send(**data):
            conn.sendall(json.dumps(data).encode() + b'\n')

        def request(kind, success=True, **fields):
            rid = len(frames)
            send(type=kind, id=rid, **fields)
            r = until(lambda f: f.get('id') == rid)
            assert r['type'] == kind+'_result' and type(r['success']) is bool, r
            if success is not None:
                assert r['success'] is success, r
            if kind == 'command':
                assert isinstance(r['output'], list) and all(isinstance(v, str) for v in r['output']), r
                assert r['callback_received'] is (success is not False) and r['output_truncated'] is False, r
                if not fields['command'].startswith('say '):
                    assert any(r['output']), r
            return r

        def wait_condition(condition, dimension=None):
            prefix = f'execute in {dimension} if ' if dimension else 'execute if '
            deadline = time.monotonic() + 12
            while time.monotonic() < deadline:
                if request('command', None, command=prefix+condition)['success']:
                    return
                time.sleep(.25)
            raise TimeoutError('server condition: '+condition)

        hello = until(lambda _: True)
        assert all(hello[k] == v for k, v in expect.items()) and CAPS <= set(hello['capabilities']), hello
        send(type='hello_ack', protocol=1, run_id=expect['run_id'], telemetry_interval_ms=1000)
        # Hello may precede Fabric server capture. Wait for actual world sampling.
        until(lambda f: f.get('type') == 'telemetry' and f.get('sample_ticks', 0) >= 2, 60)
        request('command', command='list')
        request('command', command='forceload add 0 0')
        # Ticket installation is asynchronous: confirm this specific chunk.
        wait_condition('loaded 0 100 0')
        request('command', command='execute in minecraft:the_nether run forceload add 0 0')
        wait_condition('loaded 0 64 0', dimension='minecraft:the_nether')
        request('command', command='summon minecraft:armor_stand 0 100 0 {NoGravity:1b}')
        wait_condition('entity @e[type=minecraft:armor_stand]')
        request('command', False, command='mcs_parity_nonexistent')
        tab = request('complete', buffer='time set d', cursor=10)
        assert tab['truncated'] is False, tab
        assert any('tooltip' in s and s['text'] in ('day', 'minecraft:day') and (s['start'], s['end']) == (9, 10)
                   for s in tab['suggestions']), tab
        request('complete', False, buffer='say 😀', cursor=5)
        prefix = expect['run_id'][:8]
        messages = [prefix+'-ipc', prefix+'-stdin']
        def server_chat(frame, message):
            return (frame.get('type') == 'event' and frame.get('event') == 'chat'
                    and frame.get('source') == 'server' and frame.get('message') == message)

        mark = len(frames)
        request('command', command='say '+messages[0])
        # The event can precede or follow command_result. Don't race the two
        # broadcasters, and don't wait again for a frame request() already read.
        if not any(server_chat(f, messages[0]) for f in frames[mark:]):
            until(lambda f: server_chat(f, messages[0]))
        proc.stdin.write('me parity-negative\nsay '+messages[1]+'\n')
        proc.stdin.flush()
        until(lambda f: server_chat(f, messages[1]))
        # Allow the initial unmeasured window; require two genuinely fresh snapshots after setup.
        start = int(time.time()*1000)
        s = until(lambda f: f.get('type') == 'telemetry' and f['timestamp'] > start and f['sample_seconds'] >= 3)
        samples = [(s, time.time()*1000, None, True)]
        began = time.monotonic()
        t = until(lambda f: f.get('type') == 'telemetry' and f['timestamp'] > s['timestamp'])
        samples.append((t, time.time()*1000, None, True))
        assert 0 < t['timestamp']-s['timestamp'] < 2200 and time.monotonic()-began < 2.2, (s,t)
        request('command', command='execute in minecraft:the_nether run forceload remove 0 0')
        if player_port:
            # Reuse the existing offline game-protocol client, never a backend/service bot.
            from offline_player import Player, NAME, PLAYER_UUID
            assert {'event_player_join', 'event_player_leave', 'event_player_death',
                    'event_player_advancement'} <= set(hello['capabilities'])
            actor = dict(name=NAME, uuid=str(PLAYER_UUID))
            def actor_event(kind, since=None):
                def matches(f):
                    return f.get('type') == 'event' and f.get('event') == kind
                f = next((f for f in frames[since:] if matches(f)), None) if since is not None else None
                if f is None:
                    f = until(matches)
                assert integer(f['timestamp'], 1), f
                assert all(f['player'][k] == v for k,v in actor.items()), f
                return f
            with Player(player_port, expect['mc_version']) as player:
                actor_event('player_join')
                occupied = until(lambda f: f.get('online_players') == 1)
                samples.append((occupied, time.time()*1000, actor, False))
                public = prefix+'-public'
                player.chat(public)
                report['public_echo_packet'] = player.expect_echo(public, 'public')
                f = actor_event('chat')
                assert f['message'] == public and 'source' not in f, f
                private = prefix+'-private'
                player.command('tell '+NAME+' '+private)
                report['private_echo_packet'] = player.expect_echo(private)
                advancement = 'minecraft:story/mine_stone'
                mark = len(frames)
                request('command', command=f'advancement grant {NAME} only {advancement}')
                assert actor_event('player_advancement', mark)['advancement_id'] == advancement
                # On the early 26.1 NeoForge runtime, /kill can acknowledge the target
                # immediately after login without a death. Test actual death after spawn
                # protection has settled; still require the event, not command success.
                if (expect['loader'], expect['mc_version']) == ('neoforge', '26.1'):
                    time.sleep(5)
                mark = len(frames)
                request('command', command='kill '+NAME)
                death = actor_event('player_death', mark)
                assert isinstance(death['message'], str) and NAME in death['message'], death
            actor_event('player_leave')
            empty = until(lambda f: f.get('online_players') == 0)
            samples.append((empty, time.time()*1000, None, False))
        chats = [f for f in frames if f.get('type') == 'event' and f.get('event') == 'chat']
        assert [f['message'] for f in chats] == messages + ([public] if player_port else []), chats
        assert all(f['source'] == 'server' and 'player' not in f and integer(f['timestamp'], 1) for f in chats[:2]), chats
        # Validate all captured samples; a schema regression should not hide event evidence.
        for sample, received, actor, nether_forceloaded in samples:
            telemetry(sample, received, actor, nether_forceloaded)


def launch(a, root, report):
    if a.manifest:
        manifest = json.loads(a.manifest.read_text())
        jar = a.manifest.parent / manifest['file']
        assert (manifest['loader'], manifest['protocol']) == (a.loader, 1), manifest
        version = manifest['bridge_version']
    else:
        jar = a.jar
        version = a.bridge_version
    (root/'mods').mkdir()
    installed = root/'mods/bridge.jar'
    shutil.copyfile(jar, installed)
    digest = hashlib.sha256(installed.read_bytes()).hexdigest()
    if a.manifest:
        assert digest == manifest['sha256'], 'release manifest digest mismatch'
    loader = a.loader
    report.update(artifact=str(jar.resolve()), sha256=digest, seed=str(a.seed.resolve()),
                  java=subprocess.check_output([a.java, '-version'], stderr=subprocess.STDOUT, text=True))
    report['player_test'] = a.player
    report['co_mods'] = {}
    for mod in a.co_mod:
        dest = root/'mods'/mod.name
        assert dest.suffix == '.jar' and not dest.exists(), dest
        shutil.copyfile(mod, dest)
        report['co_mods'][mod.name] = hashlib.sha256(dest.read_bytes()).hexdigest()
    shutil.copyfile(a.eula or a.seed/'eula.txt', root/'eula.txt')
    settings = [s.strip() for s in (root/'eula.txt').read_text().splitlines() if s.strip() and not s.lstrip().startswith(('#','!'))]
    assert settings == ['eula=true'], 'explicit preaccepted test EULA required'
    shutil.copytree(a.seed/'libraries', root/'libraries')
    if loader in ('neoforge', 'forge'):
        if loader == 'forge':
            directory = f'net/minecraftforge/forge/{a.mc}-{a.loader_version}'
        elif a.mc == '1.20.1':  # The early NeoForge fork retained the 'forge' artifact name.
            directory = f'net/neoforged/forge/{a.mc}-{a.loader_version}'
        else:
            directory = 'net/neoforged/neoforge/'+a.loader_version
        args = Path('libraries')/directory/'unix_args.txt'
        assert (root/args).is_file(), args
        launch_args = ['@'+str(args)]
        shim = f'forge-{a.mc}-{a.loader_version}-shim.jar'
        if loader == 'forge' and shim in (root/args).read_text():
            shutil.copyfile(a.seed/shim, root/shim)
    elif loader == 'fabric':
        args = Path('.fabric/server')/f'fabric-loader-server-{a.loader_version}-minecraft-{a.mc}.jar'
        (root/args.parent).mkdir(parents=True)
        shutil.copyfile(a.seed/args, root/args)
        shutil.copyfile(a.seed/'server.jar', root/'server.jar')
        launch_args = ['-jar', str(args)]
    else:
        raise ValueError(loader)
    port = 0
    if a.player:
        sys.dont_write_bytecode = True
        sys.path.insert(0, str(Path(__file__).resolve().parents[1]/'bridge-fabric/tests'))
        from offline_player import NAME, PLAYER_UUID
        (root/'whitelist.json').write_text(json.dumps([dict(name=NAME, uuid=str(PLAYER_UUID))]))
        with socket.socket() as reservation:
            reservation.bind(('127.0.0.1', 0))
            port = reservation.getsockname()[1]
    (root/'server.properties').write_text(f'server-ip=127.0.0.1\nserver-port={port}\nonline-mode=false\n'
        'enforce-secure-profile=false\nnetwork-compression-threshold=-1\n'
        'view-distance=2\nsimulation-distance=2\nlevel-type=minecraft:flat\nspawn-protection=0\n')
    run = uuid.uuid4().hex
    expect = dict(type='hello', protocol=1, run_id=run, loader=loader, mc_version=a.mc,
                  loader_version=a.loader_version, bridge_version=version)
    report['expected'] = expect
    sock = str(root/'ipc')
    env = {k:v for k,v in os.environ.items() if not k.startswith('MCS_BRIDGE_')}
    env.update(MCS_BRIDGE_RUN_ID=run, MCS_BRIDGE_SOCKET=sock)
    with socket.socket(socket.AF_UNIX) as listener, (root/'server.log').open('w') as log:
        listener.bind(sock)
        os.chmod(sock, 0o600)
        listener.listen(1)
        listener.settimeout(.5)
        proc = subprocess.Popen([a.java, '-XX:ActiveProcessorCount=2', '-Xmx900M', *launch_args, 'nogui'],
                                cwd=root, env=env, stdin=subprocess.PIPE, stdout=log, stderr=subprocess.STDOUT, text=True)
        try:
            deadline = time.monotonic()+90
            while proc.poll() is None and time.monotonic() < deadline:
                try:
                    conn, _ = listener.accept()
                    break
                except TimeoutError:
                    continue
            else:
                raise RuntimeError(f'no connection (server status {proc.poll()})')
            with conn:
                exercise(conn, proc, expect, report, port)
        finally:
            if proc.poll() is None:
                try:
                    proc.stdin.write('stop\n')
                    proc.stdin.flush()
                    proc.wait(25)
                except (BrokenPipeError, subprocess.TimeoutExpired):
                    proc.kill()
                    proc.wait()
            proc.stdin.close()
            report['exit_code'] = proc.returncode
        assert proc.returncode == 0, proc.returncode


def main():
    p = argparse.ArgumentParser(description=__doc__)
    group = p.add_mutually_exclusive_group(required=True)
    group.add_argument('--manifest', type=Path)
    group.add_argument('--jar', type=Path, help='unpublished source build; also specify --bridge-version')
    p.add_argument('--bridge-version')
    p.add_argument('--loader', required=True, choices=['neoforge','forge','fabric'])
    for arg in ('seed','eula'):
        p.add_argument('--'+arg, type=Path, required=arg != 'eula')
    for arg in ('mc','loader-version','java'):
        p.add_argument('--'+arg, required=True)
    p.add_argument('--co-mod', action='append', type=Path, default=[], help='explicit trusted co-mod jar (default: none)')
    p.add_argument('--player', action='store_true', help='26.x offline player telemetry, events and private-chat exclusion')
    a = p.parse_args()
    if bool(a.jar) != bool(a.bridge_version):
        p.error('--jar and --bridge-version must be supplied together')
    if not __debug__:
        p.error('assertions required: do not run with -O')
    if not all(re.fullmatch(r'[0-9][A-Za-z0-9._-]*', s) for s in (a.mc, a.loader_version)):
        p.error('expected exact version identifiers')
    report = {'passed': False, 'frames': []}
    started = time.monotonic()
    with tempfile.TemporaryDirectory(prefix='mcs-parity-') as work:
        root = Path(work)
        try:
            launch(a, root, report)
            report['passed'] = True
        except Exception as exc:
            report['failure'] = repr(exc)
            if (root/'server.log').exists():
                print((root/'server.log').read_text(errors='replace')[-6000:], file=sys.stderr)
            raise
        finally:
            report['elapsed_seconds'] = round(time.monotonic()-started, 2)
            print(json.dumps(report, indent=2))


if __name__ == '__main__':
    main()
