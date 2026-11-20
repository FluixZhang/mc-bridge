#!/usr/bin/env python3
"""26.3 paired sanity; run in a private, network-disabled test container only."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import shutil
import socket
import struct
import subprocess
import tempfile
import threading
import time
import uuid

from offline_player import NAME, PLAYER_UUID, Player


def digest(p):
    with p.open('rb') as f:
        return hashlib.file_digest(f, 'sha256').hexdigest()


def run(a, jar, version, trial):
    wd = Path(tempfile.mkdtemp(prefix='perf-'))
    shutil.copytree(a.world, wd/'benchmark', ignore=shutil.ignore_patterns('session.lock'))
    shutil.copyfile(a.server, wd/'server.jar')
    shutil.copytree(a.libraries, wd/'libraries')
    launch = wd/'.fabric/server'/a.launcher.name
    launch.parent.mkdir(parents=True)
    shutil.copyfile(a.launcher, launch)
    (wd/'mods').mkdir()
    shutil.copyfile(jar, wd/'mods/bridge.jar')
    shutil.copyfile(a.eula, wd/'eula.txt')
    actor = {'uuid': str(PLAYER_UUID), 'name': NAME}
    (wd/'whitelist.json').write_text(json.dumps([actor]))
    (wd/'ops.json').write_text(json.dumps([dict(actor, level=4, bypassesPlayerLimit=False)]))
    port = 26543  # identical inside the private network namespace of this test container
    (wd/'server.properties').write_text(f'server-ip=127.0.0.1\nserver-port={port}\nonline-mode=false\n'
            'level-name=benchmark\nview-distance=2\nsimulation-distance=2\nspawn-protection=0\n'
            'network-compression-threshold=-1\nenforce-secure-profile=false\nwhite-list=true\n'
            'enable-rcon=false\nenable-query=false\n')
    results = {'trial': trial, 'version': version, 'workdir': str(wd), 'started': time.time(),
               'host_load_1m_start': os.getloadavg()[0], 'windows': {}, 'chat_events': [],
               'settings_hash': digest(wd/'server.properties'), 'samples': []}
    socket_path = str(wd/'ipc.sock')
    run_id = uuid.uuid4().hex
    env = {k: v for k, v in os.environ.items() if not k.startswith('MCS_BRIDGE_')}
    env.update(MCS_BRIDGE_SOCKET=socket_path, MCS_BRIDGE_RUN_ID=run_id)
    with socket.socket(socket.AF_UNIX) as listener, (wd/'server.log').open('w') as log:
        listener.bind(socket_path)
        listener.listen(1)
        listener.settimeout(90)
        proc = subprocess.Popen([str(a.java), '-XX:ActiveProcessorCount=2', '-Xms256m', '-Xmx1200m',
                                 '-jar', str(launch), 'nogui'], cwd=wd, env=env, stdout=log,
                                stderr=subprocess.STDOUT, stdin=subprocess.PIPE, text=True)
        try:
            conn, _ = listener.accept()
            with conn, conn.makefile('rb') as ipc:
                conn.settimeout(30)

                def until(test):
                    end = time.monotonic() + 30
                    while time.monotonic() < end:
                        frame = json.loads(ipc.readline(1048577))
                        if frame.get('event') == 'chat':
                            assert frame['player']['uuid'] == str(PLAYER_UUID)
                            results['chat_events'].append(frame['message'])
                        if frame.get('type') == 'telemetry':
                            results['samples'].append({k: frame[k] for k in ('timestamp','sample_ticks','sample_seconds','mspt','tps','online_players')})
                        if test(frame):
                            return frame
                    raise TimeoutError('IPC deadline')

                hi = until(lambda x: x['type'] == 'hello')
                assert hi['bridge_version'] == version and hi['mc_version'] == '26.3' and hi['loader_version'] == '0.20.1', hi
                assert ('event_chat' in hi['capabilities']) == (version == '0.1.16')
                conn.sendall((json.dumps({'type':'hello_ack','protocol':1,'run_id':run_id,'telemetry_interval_ms':1000})+'\n').encode())
                until(lambda x: x.get('sample_seconds',0) >= 1)
                conn.sendall(b'{"type":"command","id":"s","command":"seed"}\n')
                seed = until(lambda x: x.get('id') == 's')
                assert seed['success'], seed
                results['world_seed'] = seed['output']
                with Player(port, '26.3') as player:
                    done = threading.Event()
                    echoes, errors = [], []

                    def game_reader():
                        try:
                            while not done.is_set():
                                kind, payload = player.receive()
                                if kind == 45: player.send(28, payload)  # keepalive
                                elif kind == 62: player.send(45, payload)  # ping
                                elif kind == 11: player.send(11, struct.pack('>f',4.0))  # chunk batch
                                elif kind == 32: raise RuntimeError(payload[:180])
                                elif kind == 66:
                                    echoes.extend(x for x in msgs if x.encode() in payload)
                        except Exception as e:
                            if not done.is_set(): errors.append(repr(e))

                    msgs = [f'paired-chat-{n:03d}-end' for n in range(32)]
                    reader = threading.Thread(target=game_reader, daemon=True)
                    reader.start()
                    try:
                        join = until(lambda x: x.get('online_players') == 1)
                        start = until(lambda x: x.get('timestamp',0) >= join['timestamp']+10000 and x.get('online_players') == 1)
                        for phase in ('idle','chat'):
                            boundaries = [start]
                            begin = time.monotonic()
                            schedule = []

                            def sender():
                                try:
                                    for i, msg in enumerate(msgs):
                                        if done.wait(max(0, begin+.1+.5*i-time.monotonic())): return
                                        player.chat(msg)
                                        schedule.append(round(time.monotonic()-begin, 4))
                                except Exception as e: errors.append(repr(e))

                            worker = None
                            if phase == 'chat':
                                worker = threading.Thread(target=sender, daemon=True)
                                worker.start()
                            for i in range(1,5):
                                boundaries.append(until(lambda x: x.get('type')=='telemetry' and x['timestamp'] >= start['timestamp']+4000*i))
                            if worker:
                                worker.join(timeout=1)
                                assert len(schedule)==32 and len(echoes)==32 and echoes==msgs and not errors, (schedule,echoes,errors)
                                results['send_seconds'] = schedule
                            # The cumulative history starts at the same first tick throughout these early samples.
                            # Delta(tick count * cumulative mean tick time) / delta(count) yields a disjoint-window mean.
                            assert all(x['online_players']==1 and 0<x['sample_seconds']<58 for x in boundaries)
                            first_tick = [x['timestamp']/1000 - x['sample_seconds'] for x in boundaries]
                            assert max(first_tick)-min(first_tick) < .02, 'tick history changed origin'
                            windows=[]
                            for x,y in zip(boundaries,boundaries[1:]):
                                ticks=y['sample_ticks']-x['sample_ticks']
                                seconds=(y['timestamp']-x['timestamp'])/1000
                                assert ticks>0 and seconds>0
                                windows.append({'from':x['timestamp'],'to':y['timestamp'],'ticks':ticks,
                                     'mspt':(y['sample_ticks']*y['mspt']-x['sample_ticks']*x['mspt'])/ticks,
                                     'tps':ticks/seconds})
                            results['windows'][phase]=windows
                            start=boundaries[-1]
                        until(lambda x: x['type']=='telemetry' and x['timestamp']>start['timestamp'])
                        assert results['chat_events'] == (msgs if version=='0.1.16' else [])
                        results['game_echo_count']=len(echoes)
                    finally:
                        done.set()
                        player.sock.shutdown(socket.SHUT_RDWR)
                        reader.join(timeout=2)
            proc.stdin.write('stop\n'); proc.stdin.flush()
            assert proc.wait(timeout=45)==0
        finally:
            if proc.poll() is None: proc.kill(); proc.wait()
    results.update(finished=time.time(),host_load_1m_end=os.getloadavg()[0])
    print('PASS', version, trial, results['windows'], flush=True)
    return results


def main():
    p=argparse.ArgumentParser(description=__doc__)
    for key in ('java','launcher','server','libraries','world','eula','baseline','candidate','output'):
        p.add_argument('--'+key,type=Path,required=True)
    a=p.parse_args()
    if not __debug__ or a.output.exists() or 'eula=true' not in a.eula.read_text().splitlines():
        raise SystemExit('requires assertions, new output and accepted test EULA')
    data={'jars':{k:digest(getattr(a,k)) for k in ('baseline','candidate','server','launcher')},
          'world_level_dat_sha256':digest(a.world/'level.dat'),'runs':[]}
    world_hash=hashlib.sha256()
    for f in sorted(a.world.rglob('*')):
        if f.is_file() and f.name!='session.lock':
            world_hash.update(str(f.relative_to(a.world)).encode()+b'\0'+bytes.fromhex(digest(f)))
    data['world_tree_sha256']=world_hash.hexdigest()
    with a.output.open('x') as out:
        try:
            for i,variant in enumerate(['baseline','candidate','candidate','baseline']):
                data['runs'].append(run(a,getattr(a,variant),'0.1.15' if variant=='baseline' else '0.1.16',i+1))
        finally:
            json.dump(data,out,indent=2);out.write('\n')


if __name__=='__main__': main()
