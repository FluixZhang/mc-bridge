"""Build the disposable 26.3 Fabric delivery-veto co-mod, never part of the release.
Usage: python3 build.py GAME_JAR LIBRARIES_DIR JAVA25_HOME OUTPUT_JAR
"""
import json
import os
import subprocess
import sys
import tempfile
import zipfile
from pathlib import Path

game, libraries, jdk, output = map(Path, sys.argv[1:])
with tempfile.TemporaryDirectory() as tmp:
    cp = os.pathsep.join(map(str, [game, *libraries.rglob('*.jar')]))
    subprocess.run([jdk/'bin/javac', '-proc:none', '-cp', cp, '-d', tmp,
                    Path(__file__).with_name('CancelDeliveryMixin.java')], check=True)
    with zipfile.ZipFile(output, 'x') as jar:
        for cls in Path(tmp).rglob('*.class'):
            jar.write(cls, cls.relative_to(tmp))
        jar.writestr('fabric.mod.json', json.dumps({'schemaVersion': 1, 'id': 'audit_delivery_veto',
            'version': '1', 'environment': 'server', 'mixins': ['audit.veto.mixins.json']}))
        jar.writestr('audit.veto.mixins.json', json.dumps({'required': True, 'minVersion': '0.8',
            'package': 'test.fabric.mixin', 'compatibilityLevel': 'JAVA_25',
            'server': ['CancelDeliveryMixin'], 'injectors': {'defaultRequire': 1}}))
