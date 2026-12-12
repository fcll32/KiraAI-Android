"""A rebuilt guest interpreter must not inherit old successful pip steps."""
import io
from pathlib import Path
import sys
import tempfile
import unittest
from unittest.mock import patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / 'runtime'))
import host_runtime as runtime


class BootstrapRepairTests(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.home = Path(temp.name)
        self.root = self.home / 'guest'
        self.code = self.root / 'opt/KiraAI'
        self.venv = self.code / 'venv'
        (self.venv / 'bin').mkdir(parents=True)
        (self.code / 'requirements.txt').write_text('example==1')
        self.python = self.venv / 'bin/python'
        self.python.symlink_to('/usr/bin/guest-only-python')
        runtime._atomic_json(self.root / '.kira-host-packages.json', {'packages': runtime._SYSTEM_PACKAGES})
        runtime._atomic_json(self.venv / '.kira-venv.json', {'version': 1})
        runtime._atomic_json(self.venv / '.kira-pip-progress.json', {'version': '26.3'})
        runtime._atomic_json(self.venv / '.kira-requirements.json',
                             {'sha256': runtime._requirements_digest(self.code)})

    def run_steps(self, fail=False):
        steps = []
        def command(native, root, home, env, argv, log):
            if 'venv' in argv:
                steps.append('venv')
                if not self.python.is_symlink():
                    self.python.symlink_to('/usr/bin/guest-only-python')
                if fail:
                    raise RuntimeError('interrupted')
            else:
                steps.append('wheel' if '--no-index' in argv else 'requirements')
        with patch.object(runtime, '_command', command), patch.object(runtime, 'state'), patch.object(runtime, '_PHASE'):
            runtime._bootstrap('/lib', self.root, self.home, {}, self.code, io.BytesIO(), node_prepared=False)
        return steps

    def test_ready_guest_symlink_is_valid_and_upstream_requirement_change_only_runs_pip(self):
        self.assertFalse(runtime._bootstrap_requires_network(self.root, self.code))
        self.assertEqual(self.run_steps(), [])
        (self.code / 'requirements.txt').write_text('example==2')
        self.assertTrue(runtime._bootstrap_requires_network(self.root, self.code))
        self.assertEqual(self.run_steps(), ['requirements'])
        self.assertEqual(self.run_steps(), [])

    def test_missing_interpreter_invalidates_both_pip_steps_even_after_interruption(self):
        self.python.unlink()
        self.assertTrue(runtime._bootstrap_requires_network(self.root, self.code))
        with self.assertRaisesRegex(RuntimeError, 'interrupted'):
            self.run_steps(fail=True)
        self.assertTrue(runtime._bootstrap_requires_network(self.root, self.code))
        self.assertEqual(self.run_steps(), ['venv', 'wheel', 'requirements'])
        self.assertEqual(self.run_steps(), [])

    def test_malformed_dependency_marker_triggers_repair(self):
        (self.venv / '.kira-requirements.json').write_text('[]')
        self.assertTrue(runtime._bootstrap_requires_network(self.root, self.code))
        self.assertEqual(self.run_steps(), ['requirements'])
