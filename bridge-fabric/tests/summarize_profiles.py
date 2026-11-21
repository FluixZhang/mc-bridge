"""Summarize passing legacy_chat_audit/runtime_audit evidence for THIS build only.

Run after :bridge-fabric:build; arguments are JSON outputs of the live harnesses.
Refuse stale JAR hashes, failed reports and out-of-profile MC/Loader combinations.
"""
import json
from pathlib import Path
import sys


def version(value):
    return tuple(map(int, value.split('.')))


def summarize(paths, manifests):
    rows = []
    for path in paths:
        report = json.loads(path.read_text())
        if not report.get('passed'):
            raise ValueError(f'{path}: not a passing run')
        manifest = manifests[report['bridge_sha256']]
        frames = report.get('frames', [])
        hello = report.get('hello') or next(f for f in frames if f['type'] == 'hello')
        game = hello['mc_version']
        loader = hello['loader_version']
        lower, upper = manifest['loader_versions'][0].split()
        if (hello['bridge_version'] != manifest['bridge_version'] or game not in manifest['mc_versions']
                or not version(lower.removeprefix('>=')) <= version(loader) <= version(upper.removeprefix('<='))):
            raise ValueError(f'{path}: mismatched release identity/range')
        gameplay = report.get('gameplay_frames', [])
        frames = frames + gameplay + report.get('events', [])
        occupied = report.get('occupied') or next((f for f in frames if f.get('online_players') == 1), None)
        sample = occupied or next(f for f in reversed(frames) if f.get('type') == 'telemetry')
        tab = report.get('complete') or next(f for f in frames if f.get('id') == 'tab')
        cmd = report.get('list') or next(f for f in frames if f['type'] == 'command_result')
        events = [f for f in frames if f.get('type') == 'event']
        rows.append({'mc': game, 'loader': loader, 'java': report['java'].split('openjdk version ')[1].splitlines()[0],
                     'artifact': manifest['artifact_id'], 'bridge_sha256': manifest['sha256'],
                     'server_sha256': report['server_sha256'], 'capabilities': hello['capabilities'],
                     'command_output': cmd['output'], 'completion': tab['suggestions'],
                     'telemetry': {k: sample[k] for k in ('tps', 'mspt', 'sample_ticks', 'online_players', 'players', 'dimensions')},
                     'events_observed': {key: sum(f['event'] == key for f in events) for key in sorted({f['event'] for f in events})},
                     'test': 'real-player/gameplay' if any(f['event'] == 'player_death' for f in events) else 'empty-server/core'})
    return sorted(rows, key=lambda r: (version(r['mc']), version(r['loader'])))


if __name__ == '__main__':
    if len(sys.argv) < 2:
        sys.exit('usage: summarize_profiles.py HARNESS_OUTPUT.json ...')
    libs = Path(__file__).resolve().parents[1] / 'build/libs'
    profiles = [json.loads((libs / file).read_text()) for file in ('manifest.json', 'java21/manifest.json', 'java25/manifest.json')]
    print(json.dumps(summarize(map(Path, sys.argv[1:]), {m['sha256']: m for m in profiles}), indent=2))
