"""Guest environment settings, telemetry default and ownership boundaries."""
import io
import asyncio
import hashlib
import json
import os
from pathlib import Path
import sys
import tempfile
import threading
import types
import unittest
import zipfile
from unittest.mock import Mock, patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / 'runtime'))
import host_runtime as runtime
from runtime_environment import EnvironmentConfigurationError, load_environment


class RuntimeEnvironmentTests(unittest.TestCase):
    def setUp(self):
        self.temporary = tempfile.TemporaryDirectory()
        self.addCleanup(self.temporary.cleanup)
        self.home = Path(self.temporary.name)
        self.path = self.home / 'linux-runtime/environment.json'
        self.path.parent.mkdir()

    def save(self, value):
        self.path.write_text(json.dumps(value, ensure_ascii=False), encoding='utf-8')

    def guest(self, extra_environment=None):
        argv = runtime._guest_argv('/apk/lib', self.home / 'root', self.home,
            ['/opt/KiraAI/venv/bin/python', '-u', '/opt/KiraAI/main.py'], 'owned-run', extra_environment)
        start = argv.index('/usr/bin/env')
        end = argv.index('/bin/sh', start)
        self.assertEqual(argv[start + 1], '-i')
        assignments = argv[start + 2:end]
        self.assertEqual(len(assignments), len({item.split('=', 1)[0] for item in assignments}))
        return argv, dict(item.split('=', 1) for item in assignments)

    def test_missing_settings_disable_telemetry_and_preserve_process_markers(self):
        _, environment = self.guest()
        self.assertEqual(environment['KIRA_TELEMETRY_ENABLED'], '0')
        self.assertEqual(environment['KIRA_LINUX_RUN_ID'], 'owned-run')
        self.assertEqual(environment['KIRA_LINUX_HOST_PID'], str(os.getpid()))
        self.assertIn(environment['KIRA_NODE_AVAILABLE'], ('0', '1', 'unknown'))

    def test_values_remain_literal_argv_assignments_and_do_not_modify_shell(self):
        value = ' leading space=a=b; $(touch /tmp/forbidden) `id` "quoted" 中文 '
        self.save({'CUSTOM_VALUE': value, 'EMPTY': '', 'KIRA_TELEMETRY_ENABLED': 'false'})
        argv, environment = self.guest()
        self.assertEqual(environment['CUSTOM_VALUE'], value)
        self.assertEqual(environment['EMPTY'], '')
        self.assertEqual(environment['KIRA_TELEMETRY_ENABLED'], 'false')
        self.assertIn('CUSTOM_VALUE=' + value, argv)
        self.assertNotIn(value, runtime._BOOTSTRAP_SHELL)
        self.assertNotIn('CUSTOM_VALUE', os.environ)

    def test_each_new_guest_reads_the_current_file_and_user_can_override_defaults(self):
        self.save({'KIRA_TELEMETRY_ENABLED': 'false', 'CUSTOM_VALUE': 'first'})
        self.assertEqual(self.guest()[1]['CUSTOM_VALUE'], 'first')
        self.save({'KIRA_TELEMETRY_ENABLED': '1', 'CUSTOM_VALUE': 'second'})
        self.assertEqual(self.guest()[1]['CUSTOM_VALUE'], 'second')
        self.assertEqual(self.guest()[1]['KIRA_TELEMETRY_ENABLED'], '1')
        self.path.unlink()
        self.assertEqual(load_environment(self.home), {'KIRA_TELEMETRY_ENABLED': '0'})

    def test_kira_allocator_defaults_are_opt_in_and_user_values_win(self):
        self.assertNotIn('MALLOC_ARENA_MAX', self.guest()[1])
        self.assertNotIn('MALLOC_MMAP_THRESHOLD_', self.guest()[1])
        environment = self.guest(runtime.KIRA_ALLOCATOR_ENVIRONMENT)[1]
        self.assertEqual(environment['MALLOC_ARENA_MAX'], '2')
        self.assertEqual(environment['MALLOC_MMAP_THRESHOLD_'], '131072')
        self.assertEqual(environment['KIRA_TELEMETRY_ENABLED'], '0')
        self.save({'MALLOC_ARENA_MAX': '4'})
        environment = self.guest(runtime.KIRA_ALLOCATOR_ENVIRONMENT)[1]
        self.assertEqual(environment['MALLOC_ARENA_MAX'], '4')
        self.assertEqual(environment['MALLOC_MMAP_THRESHOLD_'], '131072')
        self.assertEqual(runtime.KIRA_ALLOCATOR_ENVIRONMENT['MALLOC_ARENA_MAX'], '2')

    def test_invalid_settings_fail_without_echoing_values(self):
        secret = 'do-not-echo-this-value'
        cases = [[], None, {'BAD-NAME': secret}, {'9KEY': secret}, {'K' * 129: secret},
            {'VALUE': 1}, {'VALUE': None}, {'VALUE': secret + '\n'}, {'VALUE': secret + '\r'},
            {'VALUE': secret + '\0'}, {'KIRA_LINUX_RUN_ID': secret},
            {'KIRA_LINUX_HOST_PID': secret}, {'KIRA_NODE_AVAILABLE': secret},
            {f'KEY_{index}': secret for index in range(129)}]
        for value in cases:
            with self.subTest(value_type=type(value).__name__):
                self.save(value)
                with self.assertRaises(EnvironmentConfigurationError) as error:
                    load_environment(self.home)
                self.assertNotIn(secret, str(error.exception))
        for data in (b'\xff', b'{"PRIVATE":"' + secret.encode(), b'{"A":"1","A":"2"}', b' ' * 65537):
            with self.subTest(data_length=len(data)):
                self.path.write_bytes(data)
                with self.assertRaises(EnvironmentConfigurationError) as error:
                    load_environment(self.home)
                self.assertNotIn(secret, str(error.exception))

    def test_boundary_size_and_count_are_accepted(self):
        self.save({f'KEY_{index}': '' for index in range(128)})
        self.assertEqual(len(load_environment(self.home)), 129)  # includes the telemetry default
        prefix, suffix = b'{"VALUE":"', b'"}'
        self.path.write_bytes(prefix + b'x' * (65536 - len(prefix) - len(suffix)) + suffix)
        self.assertEqual(len(self.path.read_bytes()), 65536)
        self.assertEqual(len(load_environment(self.home)['VALUE']), 65536 - len(prefix) - len(suffix))

    def test_bad_settings_prevent_process_creation_and_do_not_change_ownership(self):
        self.save({'KIRA_LINUX_RUN_ID': 'must-not-replace-ownership'})
        with patch.object(runtime, '_process', None), patch.object(runtime, '_run_id', None), \
                patch.object(runtime, '_operation_cancel', threading.Event()), \
                patch.object(runtime.subprocess, 'Popen') as create:
            with self.assertRaises(EnvironmentConfigurationError):
                runtime._spawn('/apk/lib', self.home / 'root', self.home, {}, ['/bin/true'], io.BytesIO())
            create.assert_not_called()
            self.assertIsNone(runtime._process)
            self.assertIsNone(runtime._run_id)


class OfficialSeedTests(unittest.TestCase):
    def setUp(self):
        default = Path(__file__).resolve().parents[1] / 'build/runtime'
        build = Path(os.environ.get('KIRA_RUNTIME_BUILD', default))
        if 'KIRA_RUNTIME_BUILD' not in os.environ and not (build / 'assets/official-kira-seed.zip').is_file():
            self.skipTest('Prepare the official seed or set KIRA_RUNTIME_BUILD to run this integration test')
        self.build = build
        self.seed = build / 'assets/official-kira-seed.zip'
        self.pin = json.loads((Path(__file__).resolve().parents[1] / 'official-seed.json').read_text(encoding='utf-8'))
        self.integrity = json.loads((build / 'official-source-integrity.json').read_text(encoding='utf-8'))
        self.assertEqual(self.integrity['commit'], self.pin['commit'])
        self.assertEqual(self.integrity['version'], self.pin['version'])

    def test_fresh_install_uses_pinned_program_and_panel(self):
        manifest = json.loads((self.build / 'assets/host-runtime.json').read_text(encoding='utf-8'))
        self.assertEqual(manifest['frontendArtifact'], {**self.pin['frontend'], 'version': self.pin['version']})
        with tempfile.TemporaryDirectory() as folder:
            home = Path(folder)
            root = home / 'guest'
            root.mkdir()
            code = runtime._stage_source(self.seed, root, home, manifest)
            record = json.loads((home / 'linux-runtime/official-install.json').read_text())
            self.assertEqual(record['state'], 'complete')
            self.assertEqual(record['initial_commit'], self.pin['commit'])
            self.assertEqual(record['version'], self.pin['version'])
            self.assertEqual((home / 'kira-core/dist/.version').read_text(), self.pin['version'])
            for item in self.integrity['files']:
                self.assertEqual(hashlib.sha256((code / item['path']).read_bytes()).hexdigest(),
                                 item['sha256'], item['path'])

    def checked_source(self, name):
        item = next(item for item in self.integrity['files'] if item['path'] == name)
        with zipfile.ZipFile(self.seed) as package:
            source = package.read('KiraAI/' + name)
        self.assertEqual(hashlib.sha256(source).hexdigest(), item['sha256'])
        self.assertEqual(len(source), item['size'])
        return compile(source, 'official-kira-seed.zip!/KiraAI/' + name, 'exec')

    def test_official_telemetry_default_and_android_events_offline(self):
        """Exercise both paths without contacting the telemetry service."""
        network = Mock(side_effect=AssertionError('Telemetry network constructor must not run'))
        logger = Mock()
        def module(name, **attributes):
            result = types.ModuleType(name)
            result.__dict__.update(attributes)
            return result
        stubs = {
            'httpx': module('httpx', AsyncClient=network, AsyncHTTPTransport=network),
            'core': module('core'),
            'core.config': module('core.config', VERSION=self.pin['version'], KiraConfig=object),
            'core.db': module('core.db'),
            'core.db.service': module('core.db.service', DatabaseService=object),
            'core.logging_manager': module('core.logging_manager', get_logger=lambda *args: logger),
            'core.statistics': module('core.statistics', Statistics=object),
            'core.utils': module('core.utils'),
            'core.utils.path_utils': module('core.utils.path_utils', get_data_path=lambda: self.build),
            'core.utils.system_info': module('core.utils.system_info', collect_system_profile=lambda: {}, get_anonymous_machine_id=Mock()),
            'core.telemetry': module('core.telemetry'),
            'core.telemetry.geolocation': module('core.telemetry.geolocation', fetch_country_code=network),
            'core.telemetry.models': module('core.telemetry.models'),
        }
        config = Mock()
        config.get_config.return_value = {'enabled': True}
        with patch.dict(sys.modules, stubs):
            official = module('core.telemetry.client')
            official.__package__ = 'core.telemetry'
            exec(self.checked_source('core/telemetry/models.py'), stubs['core.telemetry.models'].__dict__)
            exec(self.checked_source('core/telemetry/client.py'), official.__dict__)
            for disabled in ('0', 'false', 'no'):
                with self.subTest(disabled=disabled), patch.dict(os.environ, {'KIRA_TELEMETRY_ENABLED': disabled}):
                    client = official.TelemetryClient(None, config)
                    self.assertFalse(client.enabled)
                    asyncio.run(client.initialize())
                    self.assertIsNone(client._http_client)
                    self.assertIsNone(client._worker_task)
                    self.assertIsNone(client._init_task)
            config.get_config.return_value = {'client_uuid': 'offline', 'secret_key': 'offline'}
            command = runtime._official_command()
            self.assertEqual(command[0], '/usr/bin/env')
            key, value = command[1].split('=', 1)
            with patch.dict(os.environ, {key: value, 'KIRA_TELEMETRY_ENABLED': '1'}):
                client = official.TelemetryClient(None, config)
                client.send_system_startup()
                client.send_system_shutdown(123)
                for expected in ('system_startup', 'system_shutdown'):
                    payload = client._send_queue.get_nowait().to_payload()
                    self.assertEqual(payload['event_type'], expected)
                    self.assertEqual(payload['data']['launch_source'], 'android')
        network.assert_not_called()


if __name__ == '__main__':
    unittest.main()
