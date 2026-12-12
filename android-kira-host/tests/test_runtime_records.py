"""Host records must be readable across the Android/Python process boundary."""
from concurrent.futures import ThreadPoolExecutor
import json
from pathlib import Path
import sys
import tempfile
import unittest
from unittest.mock import patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / 'runtime'))
import component_policy as policy
from runtime_records import STATUS_LIMIT, write_json
from runtime_paths import read_private_json


class RecordTests(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.path = Path(temp.name) / 'status.json'

    def test_oversized_diagnostics_preserve_owner_and_flags(self):
        text = '过长的说明' * 30000
        component = dict(state='error', detail=text, unsafe_stop=True, run_id='id')
        write_json(self.path, dict(pid=11, detail=text, progress=45, components={'snowluma': component}))
        saved = read_private_json(self.path)
        self.assertEqual((saved['pid'], saved['progress']), (11, 45))
        bridge = saved['components']['snowluma']
        self.assertTrue(bridge['unsafe_stop'])
        self.assertEqual(bridge['run_id'], 'id')
        self.assertTrue(bridge['detail'].endswith('…'))
        self.assertEqual(component['detail'], text)

    def test_failed_publication_retains_previous_generation(self):
        write_json(self.path, {'pid': 19})
        for call in ('os.fsync', 'os.replace'):
            with self.subTest(call=call), patch(call, side_effect=OSError('disk')), self.assertRaises(OSError):
                write_json(self.path, {'pid': 98}, durable=True)
        with self.assertRaises(OSError):
            write_json(self.path, {'identity': 'A' * STATUS_LIMIT})
        self.assertEqual(read_private_json(self.path), {'pid': 19})
        self.assertEqual(list(self.path.parent.iterdir()), [self.path])

    def test_readers_never_see_a_partial_record(self):
        def exchange(i):
            write_json(self.path, {'id': i, 'value': str(i) * 2048})
            result = json.loads(self.path.read_bytes())
            self.assertEqual(result['value'], str(result['id']) * 2048)
        with ThreadPoolExecutor(4) as pool:
            list(pool.map(exchange, range(60)))
        self.assertEqual(list(self.path.parent.iterdir()), [self.path])

    def test_control_plan_retains_blockers_and_selection(self):
        self.assertIsNone(policy.desired_after('backup'))
        self.assertEqual(policy.intent_change(4, 'outer_exit', None), {'revision': 5})
        self.assertEqual(policy.intent_change(5, 'cleanup_unconfirmed', False)['blocked'], 'cleanup_unconfirmed')
        for selected in (True, False):
            for installed in (True, False):
                for recovering in (True, False):
                    args = dict(selected=selected, installed=installed, installing=False,
                                desired=True, recovering=recovering)
                    self.assertEqual(policy.accepts('snowluma', 'start', **args), selected and installed and recovering)
                    self.assertEqual(policy.accepts('snowluma', 'install', **args), selected and not installed)
                    self.assertTrue(policy.accepts('snowluma', 'stop', **args))
        with self.assertRaises(ValueError):
            policy.validate_command('kira', 'install')
