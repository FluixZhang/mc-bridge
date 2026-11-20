"""Shared live gameplay assertions; all commands go through negotiated bridge IPC."""
import hashlib
import uuid


def exercise(mc, connect, send, until, frames, team_death=False):
    modern = mc.startswith('26.') or mc == '1.21.11'
    adv_rule = 'show_advancement_messages' if modern else 'announceAdvancements'
    death_rule = 'show_death_messages' if modern else 'showDeathMessages'
    visible = 'minecraft:story/mine_stone'
    hidden = 'minecraft:story/smelt_iron'
    recipe = 'minecraft:recipes/brewing/blaze_powder'
    seq = 0

    def command(text):
        nonlocal seq
        seq += 1
        key = f'gameplay-{seq}'
        send({'type': 'command', 'id': key, 'command': text})
        result = until(lambda x: x.get('id') == key)
        assert result.get('success') and result.get('callback_received'), (text, result)

    command('scoreboard objectives add auditDeaths deathCount')
    cases = [('QuietAudit', False), ('PublicAudit', True)]
    if team_death:
        cases.append(('TeamAudit', True))
    for name, enabled in cases:
        actor = str(uuid.UUID(bytes=hashlib.md5(('OfflinePlayer:' + name).encode()).digest(), version=3))
        start = len(frames)
        with connect(name):
            until(lambda f: f.get('event') == 'player_join' and f['player']['uuid'] == actor)
            if mc.startswith('26.'):
                # Allow the dedicated server's 60-tick client-load grace period to elapse.
                # Keep the scoreboard assertion below: /kill accepting a target is insufficient.
                for _ in range(5):
                    until(lambda f: f.get('type') == 'telemetry'
                          and any(p.get('uuid') == actor for p in f.get('players', [])))
            # TeamAudit follows PublicAudit with both rules already enabled. On 26.3
            # setting a rule to its current value reports a command failure.
            if name != 'TeamAudit':
                command(f'gamerule {death_rule} {str(enabled).lower()}')
                command(f'gamerule {adv_rule} {str(enabled).lower()}')
            command(f'advancement grant {name} only {visible if enabled else hidden}')
            command(f'advancement grant {name} only {recipe}')
            command(f'advancement grant {name} only minecraft:adventure/kill_all_mobs minecraft:blaze')
            if name == 'TeamAudit':
                command('team add restricted')
                command('team modify restricted deathMessageVisibility never')
                command(f'team join restricted {name}')
            command(f'kill {name}')
            # /kill reports success even during initial player-load invulnerability.
            # A death-count objective proves that both real deaths happened.
            command(f'execute if score {name} auditDeaths matches 1')
            # Drain through the next tick sample and disconnect before counting frames.
            until(lambda f: f.get('type') == 'telemetry')
        until(lambda f: f.get('event') == 'player_leave' and f['player']['uuid'] == actor)
        observed = [f for f in frames[start:] if f.get('event') in ('player_death', 'player_advancement')]
        assert all(f['player']['uuid'] == actor and f['player']['name'] == name for f in observed), observed
        if enabled:
            assert observed[0]['title'] == 'Stone Age' and observed[0]['description'] == 'Mine Stone with your new Pickaxe', observed
        if name == 'TeamAudit':
            assert [f['event'] for f in observed] == ['player_advancement'], observed
            assert observed[0]['advancement_id'] == visible, observed
        elif enabled:
            assert [f['event'] for f in observed] == ['player_advancement', 'player_death'], observed
            assert observed[0]['advancement_id'] == visible, observed
            assert name in observed[1]['message'], observed
        else:
            assert not observed, observed
