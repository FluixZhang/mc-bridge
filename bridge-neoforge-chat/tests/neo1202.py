"""Focused packaged-artifact regression for NeoForge 1.20.2 / release 0.1.20.
Run after :bridge-neoforge-1.20.2:build; no Java/server execution.
"""
import json
from pathlib import Path
import zipfile
from ranges import check


root = Path(__file__).resolve().parents[2]
manifest = check(root / 'bridge-neoforge-1.20.2/build/libs')
assert manifest['artifact_id'] == 'mc-bridge-neoforge-1.20.2-20.2.x-0.1.20'
assert manifest['bridge_version'] == '0.1.20'
assert manifest['mc_versions'] == ['1.20.2']
assert manifest['loader_versions'] == ['>=20.2.86 <=20.2.93']
assert manifest['java_major'] == 17
with zipfile.ZipFile(root / 'bridge-neoforge-1.20.2/build/libs' / manifest['file']) as jar:
    config = json.loads(jar.read('mcs_bridge.neoforge.chat.json'))
    assert config['required'] is True and config['injectors']['defaultRequire'] == 1
    assert config['mixins'] == ['ClassicChatMixin'], config
    classes = [name for name in jar.namelist() if name.endswith('.class')]
    assert not any(name.endswith('/PublicChatMixin.class') for name in classes)
    classic = jar.read('dev/mcs/bridge/neoforge/chat/mixin/ClassicChatMixin.class')
    assert int.from_bytes(classic[6:8], 'big') == 61
    assert b'Lorg/spongepowered/asm/mixin/injection/ModifyArg;' in classic
    assert b'Lcom/llamalad7/mixinextras/sugar/Local;' in classic
    assert b'Lorg/spongepowered/asm/mixin/injection/Inject;' in classic
    for name in classes:
        bytecode = jar.read(name)
        assert b'Lorg/spongepowered/asm/mixin/injection/ModifyArgs;' not in bytecode, name
        assert b'org/spongepowered/asm/mixin/injection/invoke/arg/Args' not in bytecode, name
    assert not any(name.startswith('com/llamalad7/') or 'mixinextras-' in name for name in jar.namelist())
    assert f"Implementation-Version: {manifest['bridge_version']}" in jar.read('META-INF/MANIFEST.MF').decode()

# Tie the selectable output to BOTH real-runtime endpoint observations.
evidence = json.loads((Path(__file__).parent / 'evidence-0.1.20.json').read_text())
assert evidence['artifact'] == manifest
assert {run['loader'] for run in evidence['runs']} == {'20.2.86', '20.2.93'}
for run in evidence['runs']:
    chat, parity = run['chat'], run['parity']
    assert chat['jar_sha256'] == parity['sha256'] == manifest['sha256']
    assert chat['hello']['loader_version'] == parity['expected']['loader_version'] == run['loader']
    assert chat['hello']['bridge_version'] == parity['expected']['bridge_version'] == '0.1.20'
    assert parity['passed'] is True and parity['exit_code'] == 0
    assert [frame['message'] for frame in chat['chats']] == ['physical-stdin', 'panel-ipc']
    assert all(frame['source'] == 'server' and 'player' not in frame for frame in chat['chats'])
print('NeoForge 1.20.2: single-argument mixin, exact release metadata and both endpoint evidence PASS')
