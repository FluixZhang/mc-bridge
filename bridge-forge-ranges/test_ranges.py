"""Offline regression tests for descriptor widening and the fail-closed promotion gate."""
import contextlib
import io
import json
import tempfile
import tomllib
import unittest
from pathlib import Path
from unittest.mock import patch
from zipfile import ZipFile

import build
from declaration import admits_forge


class Gate(unittest.TestCase):
    def setUp(self):
        self.mc, self.lo, self.hi = '26.1', '62.0.0', '62.0.9'
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        self.enterContext(patch.object(build, 'HERE', self.root))
        self.enterContext(contextlib.redirect_stdout(io.StringIO()))
        self.write('matrix', {self.mc: [self.lo, self.hi]})
        self.changed = False
        self.enterContext(patch.object(build, 'source', self.exact))

    def write(self, name, obj):
        (self.root / f'{name}.json').write_text(json.dumps(obj))

    def exact(self, mc, forge):
        return {build.DESCRIPTOR: f'''[[mods]]
version="0.1.19"
[[dependencies.mcs_bridge]]
modId="forge"
versionRange="[{forge}]"
[[dependencies.mcs_bridge]]
modId="minecraft"
versionRange="[{mc}]"
'''.encode(), build.MANIFEST: b'Implementation-Version: 0.1.19\r\n',
                'sample.class': b'changed' if forge == self.hi and self.changed else b'original'}

    def test_candidate_probe_preflight(self):
        for declared, allowed, excluded in [
            ('[49.0.2]', ['49.0.2'], ['49.0.3']),
            ('[49.0.1,49.0.2]', ['49.0.1', '49.0.2'], ['49.0.0', '49.0.3']),
            ('[62.0.0,62.1.0)', ['62.0.0', '62.0.10'], ['61.9.9', '62.1.0', '62.1.0-beta']),
            ('[62.0.0,)', [], ['62.0.1']),
        ]:
            for v in allowed:
                self.assertTrue(admits_forge(declared, v), (declared, v))
            for v in excluded:
                self.assertFalse(admits_forge(declared, v), (declared, v))

    def test_candidate_loader_declaration(self):
        for mc, low, high, expected in [
            ('1.20.3', '49.0.1', '49.0.2', '[49.0.1,49.0.2]'),
            ('1.20.4', '49.0.3', '49.2.13', '[49.0.3,49.3.0)'),
            ('1.20.6', '50.1.0', '50.2.15', '[50.1.0,50.3.0)'),
            ('26.1', self.lo, self.hi, '[62.0.0,62.1.0)'),
        ]:
            for version, wanted in [(build.CURRENT, expected), (build.HISTORICAL, f'[{low},{high}]')]:
                files = build.payload(mc, high, low, high, version)
                mod = tomllib.loads(files[build.DESCRIPTOR].decode())
                self.assertEqual(mod['mods'][0]['version'], version)
                self.assertEqual({d['modId']: d['versionRange'] for d in mod['dependencies']['mcs_bridge']},
                                 {'minecraft': f'[{mc}]', 'forge': wanted})

    def test_gate(self):
        jar = build.build(self.mc, candidate=True)
        manifest = jar.parent / 'manifest.json'
        self.assertFalse(manifest.exists())
        reviewed = {'sha256': build.sha(jar.read_bytes()),
                    'gameplay': {v: {'exit_code': 0} for v in [self.lo, self.hi]}}
        self.write('verified', {self.mc: reviewed})
        # Raw transcript identity is exercised separately with the archived runs.
        self.enterContext(patch.object(build, 'check_samples'))
        build.build(self.mc)
        self.assertTrue(manifest.exists())
        self.changed = True
        with self.assertRaisesRegex(ValueError, 'payloads differ'):
            build.build(self.mc)
        self.assertFalse(manifest.exists())
        self.changed = False
        for update in [{'sha256': '0' * 64}, {'gameplay': {self.lo: {'exit_code': 0}}}]:
            self.write('verified', {self.mc: reviewed | update})
            manifest.write_text('stale')
            with self.assertRaisesRegex(ValueError, 'endpoint evidence'):
                build.build(self.mc)
            self.assertFalse(manifest.exists())


class BuiltMatrix(unittest.TestCase):
    def test_evidence(self):
        matrix = build.load(build.HERE / 'matrix.json')
        evidence = build.load(build.HERE / 'verified.json')
        self.assertEqual(set(matrix), set(evidence))
        for mc, (lo, hi) in matrix.items():
            build.check_samples(mc, evidence[mc]['sha256'], evidence[mc]['gameplay'], build.HISTORICAL)
            for loader in (lo, hi):
                run = evidence[mc]['gameplay'][loader]
                self.assertEqual(run['exit_code'], 0)
                self.assertEqual(run['event_counts'], dict(chat=5 if mc.startswith('26.') else 8,
                                 player_join=4, player_leave=4, player_advancement=2, player_death=1))
                if mc.startswith('26.'):
                    self.assertGreater(run['parity_frames'], 0)

    def test_built_artifacts(self):
        # Run after reconstructing the pinned source artifacts and invoking build.py.
        for mc, (lo, hi) in build.load(build.HERE / 'matrix.json').items():
            libs = build.HERE / 'build' / mc / 'libs'
            metadata = build.load(libs / 'manifest.json')
            jar = libs / metadata['file']
            self.assertEqual(metadata['loader'], 'forge')
            self.assertEqual(metadata['mc_versions'], [mc])
            self.assertEqual(metadata['loader_versions'], [f'>={lo} <={hi}'])
            self.assertEqual(metadata['sha256'], build.sha(jar.read_bytes()))
            self.assertEqual(metadata['size'], jar.stat().st_size)
            with ZipFile(jar) as z:
                descriptor = tomllib.loads(z.read(build.DESCRIPTOR).decode())
                self.assertEqual(descriptor['mods'][0]['version'], metadata['bridge_version'])
                self.assertEqual({r['modId']: r['versionRange'] for r in descriptor['dependencies']['mcs_bridge']},
                                 {'minecraft': f'[{mc}]', 'forge': f'[{lo},{hi}]'})
                entry, = [n for n in z.namelist() if n.endswith(('/McsBridge26.class', '/McsBridgeForgeModern.class'))]
                self.assertEqual(int.from_bytes(z.read(entry)[6:8], 'big'), metadata['java_major'] + 44)


if __name__ == '__main__':
    unittest.main()
