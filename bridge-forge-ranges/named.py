"""Additional release checks for Java 21 NAMED artifacts built by build.py."""
from collections import Counter
import json


EVENTS = {'chat': 8, 'player_join': 4, 'player_leave': 4, 'player_death': 1, 'player_advancement': 2}


def check_live(mc, endpoints, version, digest, evidence):
    for forge in endpoints:
        row = json.loads((evidence / f'{mc}-{forge}.json').read_text())
        hello = row['hello']
        if ([hello[k] for k in ('protocol', 'loader', 'mc_version', 'loader_version', 'bridge_version')]
                != [1, 'forge', mc, forge, version]
                or row['players'] is not True or type(row['exit_code']) != int or row['exit_code'] != 0
                or row['sha256'] != digest or Counter(e['event'] for e in row['events']) != EVENTS):
            raise ValueError(f'Missing passing real-player evidence for {mc}/{forge} digest {digest}')
