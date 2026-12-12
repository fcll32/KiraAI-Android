"""Exercise release pin failures without downloading or modifying any real inputs."""
import hashlib
import json
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest
from unittest.mock import patch
import zipfile

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import prepare_assets as assets


class ReleasePinTests(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.root = Path(folder.name)
        self.config = self.root / 'pin.json'
        self.dist = self.root / 'artifacts/dist-v1.2.3.zip'
        self.dist.parent.mkdir()
        wheel = self.root / 'artifacts/pip/pip.whl'
        wheel.parent.mkdir()
        wheel.write_bytes(b'pip')
        assets.write_json(self.dist.parent / 'pip-progress-manifest.json',
                          dict(filename=wheel.name, package_version='1', **self.digest(wheel)))
        repo = self.root / 'v1.2.3'
        defaults = repo / 'core/config/default.py'
        defaults.parent.mkdir(parents=True)
        defaults.write_text('VERSION = "v1.2.3"\n')
        def git(*args):
            return subprocess.check_output(['git', '-C', str(repo), *args], text=True).strip()
        git('init', '-q')
        git('add', '.')
        git('-c', 'user.name=Test', '-c', 'user.email=test@example.invalid',
            '-c', 'commit.gpgsign=false', 'commit', '-qm', 'fixture')
        self.pin = dict(version='v1.2.3', commit=git('rev-parse', 'HEAD'))
        self.panel('v1.2.3')
        patches = patch.multiple(assets, SEED_CONFIG=self.config, OFFICIAL_ROOT=self.root,
                                 RUNTIME=self.root, OUTPUT=self.root / 'out')
        patches.start()
        self.addCleanup(patches.stop)

    @staticmethod
    def digest(path):
        return dict(size=path.stat().st_size, sha256=hashlib.sha256(path.read_bytes()).hexdigest())

    def panel(self, version):
        with zipfile.ZipFile(self.dist, 'w') as archive:
            archive.writestr('dist/.version', version + '\n')
            archive.writestr('dist/icon.png', b'icon')
        self.pin['frontend'] = self.digest(self.dist)
        assets.write_json(self.config, self.pin)

    def test_reproducible_seed_and_manifest(self):
        repo, _, panel = assets.original_seed()
        self.assertEqual(repo['initial_commit'], self.pin['commit'])
        self.assertEqual(panel, dict(version=self.pin['version'], **self.pin['frontend']))
        self.assertEqual(assets.original_seed()[0]['seed_sha256'], repo['seed_sha256'])

    def test_rejects_wrong_commit_size_or_digest(self):
        for key, value in [('commit', 'a' * 40), ('size', 1), ('sha256', '0' * 64)]:
            with self.subTest(key=key):
                pin = json.loads(json.dumps(self.pin))
                target = pin if key == 'commit' else pin['frontend']
                target[key] = value
                assets.write_json(self.config, pin)
                with self.assertRaisesRegex(ValueError, 'commit|integrity'):
                    assets.original_seed()

    def test_rejects_different_panel_version_even_when_digest_matches(self):
        self.panel('v2.0.0')
        with self.assertRaisesRegex(ValueError, 'frontend version'):
            assets.original_seed()

    def test_rejects_mislabeled_source_commit(self):
        (self.root / 'v1.2.3').rename(self.root / 'v2.0.0')
        self.pin['version'] = 'v2.0.0'
        self.dist = self.dist.with_name('dist-v2.0.0.zip')
        self.panel('v2.0.0')
        with self.assertRaisesRegex(ValueError, 'source version'):
            assets.original_seed()
