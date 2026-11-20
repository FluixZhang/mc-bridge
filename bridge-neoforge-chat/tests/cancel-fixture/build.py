"""Build disposable 26.x moderation fixture, not included in any release artifact.
Usage: python3 build.py NEO_RUNTIME JAVA25_HOME OUTPUT_JAR
"""
from pathlib import Path
import json
import os
import subprocess
import sys
import tempfile
import zipfile

runtime, jdk, output = map(Path,sys.argv[1:])
libs = runtime/'libraries/net/neoforged'
args, = libs.glob('neoforge/*/unix_args.txt')
lines = args.read_text().splitlines()
cp = [*libs.glob('minecraft-server-patched/*/*.jar'), *libs.glob('neoforge/*/*-universal.jar')]
cp += [runtime/p for p in lines[lines.index('-classpath')+1].split(':')]
with tempfile.TemporaryDirectory() as tmp:
    subprocess.run([jdk/'bin/javac','-proc:none','-cp',os.pathsep.join(map(str,cp)),'-d',tmp,
                    *Path(__file__).parent.glob('*.java')],check=True)
    with zipfile.ZipFile(output,'w') as jar:
        for p in Path(tmp).rglob('*.class'):
            jar.write(p,p.relative_to(tmp))
        jar.writestr('META-INF/neoforge.mods.toml','''modLoader="javafml"
loaderVersion="[11,)"
license="MIT"
[[mods]]
modId="mcs_chat_cancel_test"
version="1.0.0"
[[mixins]]
config="mcs-chat-cancel-test.json"
''')
        jar.writestr('mcs-chat-cancel-test.json',json.dumps({'required':True,'minVersion':'0.8','package':'test.neoforge.mixin',
                     'compatibilityLevel':'JAVA_25','mixins':['CancelDeliveryMixin'],'injectors':{'defaultRequire':1}}))
