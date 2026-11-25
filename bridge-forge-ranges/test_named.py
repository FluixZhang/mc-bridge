"""Run with: python3 -m unittest discover -s bridge-forge-ranges -p test_named.py"""
import json
from pathlib import Path
from shutil import copytree
from tempfile import TemporaryDirectory
import unittest
import tomllib
from zipfile import ZipFile
from unittest.mock import patch

import build
import named


class NamedGate(unittest.TestCase):
    def test_reviewed_endpoints(self):
        rows = build.load(build.HERE / 'named.json')
        self.assertEqual(set(rows), {'1.20.6', '1.21.1', '1.21.8', '1.21.11'})
        self.assertTrue(set(rows).isdisjoint(build.load(build.HERE / 'matrix.json')))
        for mc, row in rows.items():
            named.check_live(mc, row['endpoints'], build.HISTORICAL, row['sha256'], build.HERE / 'evidence/named')

    def test_packaged_ranges(self):
        for mc, row in build.load(build.HERE / 'named.json').items():
            low, high = row['endpoints']
            libs = build.HERE / 'build' / mc / 'libs'
            meta = build.load(libs / 'manifest.json')
            jar = libs / meta['file']
            self.assertEqual(meta['sha256'], row['sha256'])
            self.assertEqual(build.sha(jar.read_bytes()), meta['sha256'])
            self.assertEqual(jar.stat().st_size, meta['size'])
            self.assertEqual((meta['java_major'], meta['mc_versions'], meta['loader_versions']),
                             (21, [mc], [f'>={low} <={high}']))
            with ZipFile(jar) as archive:
                desc = tomllib.loads(archive.read(build.DESCRIPTOR).decode())
                self.assertEqual({r['modId']: r['versionRange'] for r in desc['dependencies']['mcs_bridge']},
                                 {'minecraft': f'[{mc}]', 'forge': f'[{low},{high}]'})

    def test_stale_manifest_cleared_on_evidence_failure_and_candidate(self):
        mc = '1.21.8'
        with TemporaryDirectory() as td:
            root = Path(td)
            copytree(build.HERE / 'evidence/named', root / 'evidence/named')
            row = build.load(build.HERE / 'named.json')[mc]
            (root / 'named.json').write_text(json.dumps({mc: row}))
            (root / 'matrix.json').write_text('{}')
            with patch.object(build, 'HERE', root), patch.object(build, 'payload', return_value={'sample': b'fixture'}):
                jar = build.build(mc, candidate=True)
                manifest = jar.with_name('manifest.json')
                self.assertFalse(manifest.exists())
                manifest.write_text('stale')
                with self.assertRaisesRegex(ValueError, 'reviewed bytes'):
                    build.build(mc)
                self.assertFalse(manifest.exists())
                digest = build.sha(jar.read_bytes())
                row['sha256'] = digest
                (root / 'named.json').write_text(json.dumps({mc: row}))
                for forge in row['endpoints']:
                    path = root / f'evidence/named/{mc}-{forge}.json'
                    report = build.load(path)
                    report['sha256'] = digest
                    path.write_text(json.dumps(report))
                # Even correct fixture bytes cannot reuse a different bridge version's transcript.
                with self.assertRaisesRegex(ValueError, 'real-player evidence'):
                    build.build(mc)
                reviewed = build.build(mc, version=build.HISTORICAL).with_name('manifest.json')
                snapshot = reviewed.read_bytes()
                self.assertEqual(build.load(reviewed)['loader_versions'], ['>=58.0.0 <=58.1.26'])
                manifest.write_text('stale')
                build.build(mc, candidate=True)
                self.assertFalse(manifest.exists())
                self.assertEqual(reviewed.read_bytes(), snapshot)
                manifest = reviewed
                # Failure at the second endpoint must not be hidden by a passing first one.
                for bad in [{'exit_code': 137}, {'events': []}, {'players': False}, {'sha256': 'wrong'}]:
                    manifest.write_text('stale')
                    path.write_text(json.dumps(report | bad))
                    with self.assertRaisesRegex(ValueError, 'real-player evidence'):
                        build.build(mc, version=build.HISTORICAL)
                    self.assertFalse(manifest.exists())
                path.unlink()
                manifest.write_text('stale')
                with self.assertRaises(FileNotFoundError):
                    build.build(mc, version=build.HISTORICAL)
                self.assertFalse(manifest.exists())
