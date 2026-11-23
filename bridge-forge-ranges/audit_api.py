"""Offline ABI spot check. Inputs: official Maven metadata XML and directory of Maven JARs.

For every published Forge coordinate within matrix.json, supply its universal JAR;
for 26.x also supply its shim and declared eventbus JAR. Does not start a server.
"""
import argparse
import hashlib
import json
import re
import subprocess
from pathlib import Path
from xml.etree import ElementTree
from zipfile import ZipFile

from build import HERE, load

# Concrete listener types and Forge superclasses supplying inherited accessors.
SHARED = '''event/server/ServerStartedEvent event/server/ServerStoppingEvent event/server/ServerLifecycleEvent
 event/entity/EntityEvent event/entity/living/LivingEvent event/entity/player/PlayerEvent
 event/entity/player/PlayerEvent$PlayerLoggedInEvent event/entity/player/PlayerEvent$PlayerLoggedOutEvent
 event/entity/player/AdvancementEvent event/entity/player/AdvancementEvent$AdvancementEarnEvent
 event/TickEvent event/TickEvent$ServerTickEvent'''.split()
BUS6 = ['event/TickEvent$Phase', 'event/entity/living/LivingDeathEvent']
BUS7 = ['event/TickEvent$ServerTickEvent$Pre', 'event/TickEvent$ServerTickEvent$Post']


def check_member(jar, cls, name, desc):
    listing = subprocess.check_output(['javap', '-public', '-s', '-classpath', jar, cls], text=True)
    modifiers = r'public abstract ' if desc.startswith('(') else r'public static final '
    if not re.search(modifiers + r'[^\n]+ ' + name + r'(?:\([^\n]*\))?;\s+descriptor: ' + re.escape(desc) + r'\s', listing):
        raise ValueError(f'Missing {cls}.{name}:{desc} in {jar}')


def audit(metadata, cache):
    published = {v.text for v in ElementTree.parse(metadata).findall('./versioning/versions/version')}
    result = {}
    for mc, (low, high) in load(HERE / 'matrix.json').items():
        def version(v):
            return tuple(map(int, v.split('.')))
        versions = sorted((v.removeprefix(mc + '-') for v in published if re.fullmatch(re.escape(mc) + r'-\d+(?:\.\d+)+', v)), key=version)
        versions = [v for v in versions if version(low) <= version(v) <= version(high)]
        if not versions or versions[0] != low or versions[-1] != high:
            raise ValueError(f'Endpoints missing from official metadata: {mc}')
        named = mc.startswith('26.')
        classes = SHARED + (BUS7 if named else BUS6)
        # The 1.20.4 line changed these two class files without changing
        # their public shape. Compare all public members and descriptors there.
        tick_types = ['event/TickEvent', 'event/TickEvent$ServerTickEvent'] if mc == '1.20.4' else []
        classes = [c for c in classes if c not in tick_types]
        tick_api = {}
        tick_seen = set()
        baseline = None
        buses, checked = set(), set()
        for v in versions:
            prefix = f'forge-{mc}-{v}'
            jar = cache / (prefix + '-universal.jar')
            with ZipFile(jar) as archive:
                event_bytes = [archive.read('net/minecraftforge/' + cls + '.class') for cls in classes]
                for cls in tick_types:
                    key = (cls, hashlib.sha256(archive.read('net/minecraftforge/' + cls + '.class')).digest())
                    if key not in tick_seen:
                        listing = subprocess.check_output(['javap', '-public', '-s', '-classpath', jar,
                                                          'net.minecraftforge.' + cls.replace('/', '.')])
                        if listing != tick_api.setdefault(cls, listing):
                            raise ValueError(f'Different tick API: {prefix}/{cls}')
                        tick_seen.add(key)
                if not named:
                    key = hashlib.sha256(archive.read('net/minecraftforge/common/MinecraftForge.class')).hexdigest()
                    if key not in checked:
                        check_member(jar, 'net.minecraftforge.common.MinecraftForge', 'EVENT_BUS', 'Lnet/minecraftforge/eventbus/api/IEventBus;')
                        checked.add(key)
            if baseline is not None and event_bytes != baseline:
                raise ValueError(f'Forge event bytecode changed: {prefix}; review before accepting')
            baseline = event_bytes
            if named:
                with ZipFile(cache / (prefix + '-shim.jar')) as shim:
                    rows = [line.split('\t') for line in shim.read('bootstrap-shim.list').decode().splitlines()]
                for artifact, source in [('forge', jar), ('eventbus', None)]:
                    row, = [r for r in rows if (r[1] == f'net.minecraftforge:forge:{mc}-{v}:universal' if artifact == 'forge' else r[1].startswith('net.minecraftforge:eventbus:'))]
                    file = source or cache / Path(row[2]).name
                    if hashlib.sha256(file.read_bytes()).hexdigest() != row[0]:
                        raise ValueError(f'Shim digest mismatch for {file}')
                    if artifact == 'eventbus' and row[1] not in buses:
                        check_member(file, 'net.minecraftforge.eventbus.api.bus.EventBus', 'addListener',
                                     '(Ljava/util/function/Consumer;)Lnet/minecraftforge/eventbus/api/listener/EventListener;')
                        buses.add(row[1])
        result[mc] = {'published_coordinates_checked': versions, 'unchanged_event_classes': len(classes)}
        if tick_types:
            result[mc]['public_tick_signatures_identical'] = tick_types
        if buses:
            result[mc]['eventbus_coordinates'] = sorted(buses)
    return result


if __name__ == '__main__':
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument('metadata', type=Path)
    p.add_argument('cache', type=Path)
    a = p.parse_args()
    print(json.dumps(audit(a.metadata, a.cache), indent=2))
