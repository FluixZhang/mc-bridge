"""Read-only static checks; no server execution, network access, or Mixin transformation.

Pass official Fabric intermediary v2 mapping JARs as positional arguments. These establish
symbol/descriptor existence only. For callsite checks add --server <matching vanilla bundler>
with ONE mapping JAR; javap reads the original server classes (requires a JDK).

Example, using net.fabricmc:intermediary:1.20.2:v2 and Mojang's 1.20.2 server:
    python3 advancement_death_shape.py intermediary-1.20.2-v2.jar --server server.jar

Beyond the runtime matrix, mappings checked: 1.20, 1.20.2, 1.20.3, 1.20.5, 1.21,
1.21.2 through 1.21.10 inclusive. Both actual broadcast callsites also checked on 1.20.2.
Neither result is runtime evidence of installation, event delivery, or suppression behavior.
"""
import argparse
import io
import re
import subprocess
import tempfile
from pathlib import Path
from zipfile import ZipFile


def check(mapping, server):
    with ZipFile(mapping) as archive:
        header, *lines = archive.read('mappings/mappings.tiny').decode().splitlines()
    if header != 'tiny\t2\t0\tofficial\tintermediary':
        raise ValueError('expected official -> intermediary v2 mappings')
    classes = {}
    members = {}
    for line in lines:
        parts = line.split('\t')
        if parts[0] == 'c':
            _, official, owner = parts
            classes[owner] = official
        elif len(parts) == 5 and parts[1] in ('m', 'f'):
            _, kind, desc, name, inter = parts
            members[owner, kind, inter, desc] = name

    def cls(n):
        return classes['net/minecraft/class_' + str(n)]

    def member(owner, inter, types, kind='m'):
        # Replace each numbered class token with its official name in the JVM descriptor.
        desc = re.sub(r'#(\d+(?:\$class_\d+)?)', lambda m: 'L' + cls(m[1]) + ';', types)
        name = members['net/minecraft/class_' + str(owner), kind, inter, desc]
        return name, desc

    # Telemetry: the common chunk-source API remains mapped when the older server-
    # specific method disappears. ServerPlayer's covariant world getter survives
    # the removal of Entity.getWorld. Check the old field/new connection ping split.
    member(2802, 'method_14151', '()I')
    member(3222, 'method_51469', '()#3218')
    if 'net/minecraft/class_8609' in classes:
        member(3222, 'field_13987', '#3244', 'f')
        member(8609, 'method_52405', '()I')
    else:
        member(3222, 'field_13967', 'I', 'f')

    holder = 'net/minecraft/class_8779' in classes
    arg = '#8779' if holder else '#161'
    award = member(2985, 'method_12878', '(' + arg + 'Ljava/lang/String;)Z')
    announce = member(2985, 'method_53637', '(#8779#185)V') if holder else award
    member(2985, 'field_13391', '#3222', 'f')
    member(8779 if holder else 161, 'comp_1919' if holder else 'method_688', '()#2960')
    if not holder:
        member(161, 'method_686', '()#185')
    member(185, 'method_811', '()#2561')
    member(185, 'method_817', '()#2561')
    bound = '#2556$class_7602'
    member(3324, 'method_44166', '(#7471#2168' + bound + ')V')
    member(3324, 'method_44791', '(#7471Ljava/util/function/Predicate;#3222' + bound + ')V')
    member(2168, 'method_9228', '()#1297')
    member(2168, 'field_9819', '#2165', 'f')
    member(2556, 'field_39228', '#5321', 'f')
    member(2556, 'method_44833', '(#5321#2168)' + bound)
    member(7471, 'method_44862', '()Ljava/lang/String;')  # original player content
    member(7471, 'method_46291', '()#2561')  # decorated server content
    assert any(('net/minecraft/class_2556$class_7602', 'm', 'comp_919', '()L' + cls(t) + ';') in members
               for t in (2556, 6880)), 'unknown bound chat type'
    # die is mapped on LivingEntity, so mapping presence alone cannot prove a ServerPlayer override.
    die = member(1309, 'method_6078', '(#1282)V')
    name, desc = member(3324, 'method_43514', '(#2561Z)V')
    print(mapping.name, 'intermediary symbols OK:', 'holder' if holder else 'legacy')
    if server is None:
        return

    with ZipFile(server) as bundle:
        (inner_path,) = [s for s in bundle.namelist() if s.startswith('META-INF/versions/') and s.endswith('.jar')]
        inner = io.BytesIO(bundle.read(inner_path))
    with ZipFile(inner) as vanilla, tempfile.TemporaryDirectory() as tmp:
        for owner, (method, signature) in [(3222, die), (2985, announce)]:
            path = Path(tmp, 'target.class')
            path.write_bytes(vanilla.read(cls(owner) + '.class'))
            text = subprocess.check_output(['javap', '-p', '-s', '-c', str(path)], text=True)
            bodies = [s for s in text.split('\n\n') if re.search(r'\s' + re.escape(method)
                      + r'\([^\n]*\);\n    descriptor: ' + re.escape(signature) + r'\n', s)]
            needle = 'Method ' + cls(3324) + '.' + name + ':' + desc
            if len(bodies) != 1 or bodies[0].count(needle + '\n') != 1:
                raise ValueError(f'expected exactly one broadcast in class_{owner} {method}{signature}')
    print(inner_path, 'server bytecode OK: one public broadcast callsite in each target')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('mappings', nargs='+', type=Path)
    parser.add_argument('--server', type=Path)
    args = parser.parse_args()
    if args.server and len(args.mappings) != 1:
        parser.error('--server requires exactly one matching mapping')
    for mapping in args.mappings:
        check(mapping, args.server)
