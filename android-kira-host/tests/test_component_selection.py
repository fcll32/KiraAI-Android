"""Verify optional SnowLuma selection through the Python bridge and installer boundary."""
from contextlib import ExitStack, contextmanager
import importlib.util
import json
from pathlib import Path
import sys
import tempfile
import unittest
from unittest.mock import Mock, patch

RUNTIME = Path(__file__).resolve().parents[1] / 'runtime'
sys.path.insert(0, str(RUNTIME))
import snowluma_runtime


class ComponentSelectionTests(unittest.TestCase):
    def setUp(self):
        spec = importlib.util.spec_from_file_location('component_selection_fixture', RUNTIME / 'host_runtime.py')
        self.runtime = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(self.runtime)
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.home = Path(temp.name).resolve()
        self.files = self.home / 'linux-runtime'
        self.files.mkdir()
        self.root = self.home / 'guest'
        self.root.mkdir()

    def select(self, *names):
        (self.files / 'components.json').write_text(json.dumps(names), encoding='utf-8')

    def run_host(self, selection=None, actions=()):
        return self.runtime.run(self.home, '/fixture/native', '{}', '/fixture/seed.zip',
                                'x86_64', '[]', selection, json.dumps(list(actions)))

    def status(self):
        return json.loads((self.files / 'status.json').read_text(encoding='utf-8'))

    @contextmanager
    def prepared(self):
        with ExitStack() as stack:
            for name, value in {
                '_android_timezone': 'UTC', '_abi_manifest': (None, {}),
                '_node_manifest': (None, {}), '_kernel_capabilities': {},
                '_stage_native': {}, '_prepare_rootfs': self.root,
                '_prepare_node': None, '_stage_source': self.root,
                '_configure_guest': None, '_bootstrap_requires_network': False,
            }.items():
                stack.enter_context(patch.object(self.runtime, name, return_value=value))
            yield

    def ready_host(self, *, installed=False):
        runtime = self.runtime
        runtime._home = self.home
        runtime._manager_ready = True
        runtime._revisions.update(kira=0, snowluma=0)
        runtime._components.update(kira={'state': 'ready', 'installed': True},
            snowluma={'state': 'stopped', 'installed': installed, 'installing': False, 'install_failed': False})
        runtime._desired.add('kira')

    def test_new_and_legacy_all_runs_start_only_kira_without_snowluma_actions(self):
        runtime = self.runtime

        def start(name, *args, **kwargs):
            runtime._desired.discard(name)

        with self.prepared(), patch.object(runtime, '_start_component', side_effect=start) as component, \
                patch.object(snowluma_runtime, 'ensure') as ensure, patch.object(snowluma_runtime, 'prepare_launch') as configure:
            self.run_host()
            self.run_host('["kira","snowluma"]')
        self.assertEqual([call.args[0] for call in component.call_args_list], ['kira', 'kira'])
        ensure.assert_not_called()
        configure.assert_not_called()
        snowluma = self.status()['components']['snowluma']
        self.assertFalse(snowluma['selected'])
        self.assertFalse(snowluma['installed'])

    def test_legacy_selection_is_read_but_old_commands_are_refused(self):
        self.select('napcat', 'snowluma', 'kira')
        self.assertEqual(self.runtime._read_component_selection(self.home), ['snowluma', 'kira'])
        with self.assertRaises(ValueError):
            self.runtime.control('napcat', 'uninstall')
        self.select()
        self.assertEqual(self.runtime._read_component_selection(self.home), [])

    def test_dns_refresh_reaches_the_guest_only_while_its_run_lasts(self):
        runtime = self.runtime
        self.select('kira')
        during = {}

        def start(name, *args, **kwargs):
            runtime._desired.discard(name)
            during['root'] = runtime._dns_root
            during['outcome'] = runtime.refresh_dns('["223.5.5.5"]', runtime._service_owner)

        with self.prepared(), patch.object(runtime, '_start_component', side_effect=start):
            self.run_host('["kira"]')
        self.assertEqual((during['root'], during['outcome']), (self.root, 'updated'))
        self.assertIn('nameserver 223.5.5.5', (self.root / 'etc/resolv.conf').read_text(encoding='utf-8'))
        self.assertIsNone(runtime._dns_root)
        self.assertEqual(runtime.refresh_dns('["119.29.29.29"]', runtime._service_owner), 'not_ready')

    def test_empty_selection_and_uninstalled_update_skip_guest_preparation(self):
        self.select()
        update = {'component': 'snowluma', 'action': 'update'}
        with patch.object(self.runtime, '_abi_manifest') as prepare:
            self.run_host('["kira","snowluma"]', [update])
        prepare.assert_not_called()
        self.assertEqual(self.status()['state'], 'stopped')
        self.assertFalse(self.status()['components']['kira']['selected'])
        self.assertEqual(json.loads((self.files / 'components.json').read_text(encoding='utf-8')), [])

    def test_old_qq_files_do_not_enable_a_new_bridge(self):
        digest = '1' * 64
        guest = self.home / 'kira-linux' / ('rootfs-' + digest[:16])
        data = guest / 'root/.config/QQ/login.db'
        data.parent.mkdir(parents=True)
        data.write_bytes(b'legacy QQ fixture')
        marker = guest / '.kira-rootfs.json'
        marker.write_text(json.dumps({'sha256': digest}), encoding='utf-8')
        self.assertEqual(self.runtime._read_component_selection(self.home), ['kira'])
        with patch.object(self.runtime, '_abi_manifest') as prepare:
            self.run_host('["snowluma"]')
        prepare.assert_not_called()
        self.assertFalse(self.status()['components']['snowluma']['selected'])
        self.assertFalse(self.status()['components']['snowluma']['installed'])
        self.select('kira')
        self.assertEqual(self.runtime._read_component_selection(self.home), ['kira'])
        self.assertEqual(data.read_bytes(), b'legacy QQ fixture')
        (self.files / 'components.json').write_bytes('["kira"]'.encode('utf-16'))
        self.assertEqual(self.runtime._read_component_selection(self.home), [])

    def test_all_restart_obeys_current_saved_selection_and_stop_preserves_it(self):
        runtime = self.runtime
        self.ready_host(installed=True)
        self.select('kira')
        self.assertTrue(runtime.control('all', 'restart'))
        self.assertEqual(runtime._desired, {'kira'})
        self.assertEqual(runtime._revisions, {'kira': 1, 'snowluma': 0})
        self.assertTrue(runtime.control('snowluma', 'start'))
        self.assertEqual(runtime._desired, {'kira'})
        self.assertTrue(runtime.control('all', 'stop'))
        self.assertEqual(runtime._read_component_selection(self.home), ['kira'])

    def test_uninstalled_start_restart_and_update_require_explicit_install(self):
        runtime = self.runtime
        self.ready_host()
        self.select('kira', 'snowluma')
        for action in ('start', 'restart', 'update'):
            self.assertTrue(runtime.control('snowluma', action))
        self.assertEqual(runtime._revisions['snowluma'], 0)
        self.assertNotIn('snowluma', runtime._desired | runtime._maintenance.keys())
        self.assertTrue(runtime.control('snowluma', 'install'))
        queued = self.status()['components']['snowluma']
        self.assertTrue(queued['selected'])
        self.assertTrue(queued['installing'])
        self.assertFalse(queued['installed'])
        with patch.object(snowluma_runtime, 'ensure', side_effect=OSError('fixture download failed')) as ensure:
            runtime._start_component('snowluma', '/fixture/native', self.root, self.home, {}, lambda: self.root,
                                     node_prepared=False)
        ensure.assert_called_once()
        self.assertFalse(ensure.call_args.kwargs['updating'])
        status = self.status()
        self.assertTrue(status['components']['kira']['running'])
        snowluma = status['components']['snowluma']
        self.assertTrue(snowluma['install_failed'])
        self.assertFalse(snowluma['installing'])
        self.assertFalse(snowluma['installed'])

    def test_only_latest_pending_kira_maintenance_runs(self):
        runtime = self.runtime
        self.ready_host()
        for first, last in (('backup', 'restore'), ('restore', 'backup')):
            with self.subTest(last=last):
                runtime._desired.clear()
                runtime.control('kira', first)
                runtime.control('kira', last)
                with patch.object(runtime, '_backup_kira') as backup, patch.object(runtime, '_restore_kira') as restore:
                    runtime._start_component('kira', '/native', self.root, self.home, {}, Mock(), node_prepared=False)
                self.assertEqual((backup.call_count, restore.call_count), (last == 'backup', last == 'restore'))

    def test_new_update_does_not_execute_a_superseded_uninstall(self):
        runtime = self.runtime
        self.ready_host(installed=True)
        runtime.control('snowluma', 'uninstall')
        runtime.control('snowluma', 'update')
        with patch.object(runtime, '_uninstall_snowluma') as uninstall, patch.object(snowluma_runtime, 'ensure',
                return_value={'installed': True, 'version': 'test', 'qq_version': 'test'}) as update, \
                patch.object(snowluma_runtime, 'prepare_launch'):
            runtime._start_component('snowluma', '/native', self.root, self.home, {}, Mock(), node_prepared=False)
        uninstall.assert_not_called()
        update.assert_called_once()
        self.assertTrue(update.call_args.kwargs['updating'])

    def test_restart_cancelled_after_restore_does_not_claim_old_data(self):
        runtime = self.runtime
        self.ready_host()
        runtime.control('kira', 'restore')
        def restored(*args):
            runtime._component_state('kira', 'stopped', '已恢复', restored='backups/test.tar')
            runtime._active_cancel.set()
        with patch.object(runtime, '_restore_kira', side_effect=restored):
            runtime._start_component('kira', '/native', self.root, self.home, {}, Mock(), node_prepared=False)
        status = self.status()['components']['kira']
        self.assertEqual(status['restored'], 'backups/test.tar')
        self.assertNotIn('没有改动', status['detail'])
        self.assertIn('已恢复', status['detail'])

    def test_live_peer_does_not_bypass_kira_restore_recovery(self):
        runtime = self.runtime
        self.ready_host(installed=True)
        runtime._components['snowluma']['state'] = 'ready'
        prepare = Mock(side_effect=AssertionError('interrupted swap must be resolved first'))
        with patch.object(runtime, 'recover_restore', side_effect=ValueError('incomplete swap')):
            runtime._start_component('kira', '/native', self.root, self.home, {}, prepare, node_prepared=False)
        prepare.assert_not_called()
        self.assertEqual(self.status()['components']['kira']['state'], 'error')
        self.assertTrue(self.status()['components']['snowluma']['running'])

    def test_cold_maintenance_matches_live_controls(self):
        runtime = self.runtime
        self.select('kira')
        actions = [{'component': 'kira', 'action': action} for action in ('restore', 'backup')]
        with self.prepared(), patch.object(runtime, '_restore_kira') as restore, patch.object(runtime, '_backup_kira') as backup:
            self.run_host('[]', actions)
        restore.assert_not_called()
        backup.assert_called_once()

    def test_stop_clears_only_target_pending_operation(self):
        runtime = self.runtime
        self.ready_host(installed=True)
        runtime.control('snowluma', 'update')
        runtime.control('kira', 'restore')
        runtime.control('kira', 'stop')
        self.assertEqual(runtime._maintenance, {'snowluma': 'update'})

    def test_cold_explicit_install_queues_snowluma_only(self):
        runtime = self.runtime
        self.select('kira', 'snowluma')
        observed = []

        def start(name, *args, **kwargs):
            observed.append((name, runtime._desired.copy(), runtime._maintenance.copy()))
            runtime._maintenance.pop(name, None)
            runtime._desired.discard(name)

        with self.prepared(), patch.object(runtime, '_start_component', side_effect=start):
            self.run_host('[]', [{'component': 'snowluma', 'action': 'install'}])
        self.assertEqual(observed, [('snowluma', {'snowluma'}, {'snowluma': 'install'})])

    def test_recovery_with_incomplete_program_can_run_before_any_seed_check(self):
        runtime = self.runtime
        self.select('kira')
        with self.prepared(), patch.object(runtime, '_stage_source', side_effect=ValueError('incomplete')) as seed, \
                patch.object(runtime, '_restore_kira') as restore:
            self.run_host('[]', [{'component': 'kira', 'action': 'restore'}])
        restore.assert_called_once()
        seed.assert_not_called()

    def test_bad_kira_seed_does_not_cancel_independent_snowluma_install(self):
        runtime = self.runtime
        self.select('kira', 'snowluma')
        with self.prepared(), patch.object(runtime, '_stage_source', side_effect=ValueError('incomplete')), \
                patch.object(snowluma_runtime, 'ensure', side_effect=RuntimeError('offline fixture')) as install:
            self.run_host('["kira"]', [{'component': 'snowluma', 'action': 'install'}])
        install.assert_called_once()
        self.assertEqual(self.status()['components']['kira']['error'], 'ValueError')
        self.assertEqual(self.status()['components']['snowluma']['error'], 'RuntimeError')

    def test_offline_kira_bootstrap_reports_network_requirement_without_starting_apt(self):
        runtime = self.runtime
        self.select('kira')
        with self.prepared(), patch.object(runtime, '_bootstrap_requires_network', return_value=True), \
                patch.object(runtime, '_command') as command:
            self.run_host('["kira"]')
        command.assert_not_called()
        status = self.status()
        self.assertTrue(status['network_required'])
        self.assertIn('联网', status['detail'])
        self.assertEqual(status['components']['kira']['error'], 'RuntimeNetworkRequiredError')
        self.assertIsNone(status['components']['kira']['recovery_blocked'])

    def test_snowluma_guest_can_run_before_the_kira_directory_exists(self):
        runtime = self.runtime
        with patch.object(runtime, '_active_component', 'snowluma'):
            cmd = runtime._guest_argv('/native', self.root, self.home, ['/bin/true'], 'run')
        self.assertEqual(cmd[cmd.index('-w') + 1], '/')
        self.assertFalse((self.root / 'opt/KiraAI').exists())

    def test_unwritable_component_log_releases_ownership_and_allows_next_component(self):
        runtime = self.runtime
        self.select('kira', 'snowluma')
        (self.files / 'kira.log').mkdir()
        with self.prepared(), patch.object(snowluma_runtime, 'ensure', side_effect=RuntimeError('offline')) as install:
            self.run_host('["kira"]', [{'component': 'snowluma', 'action': 'install'}])
        install.assert_called_once()
        self.assertIsNone(runtime._active_component)
        self.assertIsNone(runtime._active_cancel)
        kira = self.status()['components']['kira']
        self.assertEqual(kira['state'], 'error')
        self.assertIn('日志', kira['detail'])

    def start_bridge(self):
        self.runtime._start_component('snowluma', '/native', self.root, self.home, {}, Mock(), node_prepared=False)
        status = self.status()['components']
        self.assertTrue(status['kira']['running'])
        return status['snowluma']

    def test_installed_files_survive_launch_setup_failure(self):
        runtime = self.runtime
        self.ready_host()
        self.select('kira', 'snowluma')
        runtime.control('snowluma', 'install')
        verified = {'installed': True, 'version': snowluma_runtime.VERSION, 'qq_version': snowluma_runtime.QQ_VERSION}
        with patch.object(snowluma_runtime, 'ensure', return_value=verified), \
                patch.object(snowluma_runtime, 'prepare_launch', side_effect=OSError('cannot write settings')):
            status = self.start_bridge()
        self.assertEqual(status['state'], 'error')
        self.assertFalse(status['install_failed'])
        self.assertFalse(status['installing'])
        for key, value in verified.items():
            self.assertEqual(status[key], value)
        runtime.control('snowluma', 'start')
        self.assertIn('snowluma', runtime._desired)
        self.assertNotIn('snowluma', runtime._maintenance)

    def test_incomplete_install_result_cannot_launch(self):
        self.ready_host()
        self.select('kira', 'snowluma')
        self.runtime.control('snowluma', 'install')
        missing = {'installed': False, 'version': None, 'qq_version': None}
        with patch.object(snowluma_runtime, 'ensure', return_value=missing), \
                patch.object(snowluma_runtime, 'prepare_launch') as launch, \
                patch.object(self.runtime, '_spawn', side_effect=AssertionError('incomplete bridge')):
            status = self.start_bridge()
        launch.assert_not_called()
        self.assertFalse(status['installed'])
        self.assertTrue(status['install_failed'])
        self.assertEqual(status['state'], 'error')

    def test_offline_repair_does_not_initialize_a_login(self):
        self.ready_host(installed=True)
        self.runtime.control('snowluma', 'update')
        verified = {'installed': True, 'version': snowluma_runtime.VERSION, 'qq_version': snowluma_runtime.QQ_VERSION}
        with patch.object(snowluma_runtime, 'ensure', return_value=verified), \
                patch.object(snowluma_runtime, 'prepare_launch') as launch:
            status = self.start_bridge()
        launch.assert_not_called()
        self.assertEqual(status['state'], 'stopped')
        self.assertEqual(status['version'], verified['version'])

    def test_failed_uninstall_uses_remaining_files_to_choose_next_action(self):
        self.ready_host(installed=True)
        self.select('kira', 'snowluma')
        runtime = self.runtime
        for present in (True, False):
            with self.subTest(present=present):
                runtime._components['snowluma'].update(installed=True, version='old', qq_version='old')
                runtime.control('snowluma', 'uninstall')
                (self.files / 'snowluma-uninstall-request.json').write_text('{"schema":"snowluma-uninstall-request/v1"}')
                remaining = {'installed': present, 'version': 'v' if present else None, 'qq_version': 'qq' if present else None}
                def fail(*args):
                    self.assertEqual(self.status()['components']['snowluma']['state'], 'uninstalling')
                    raise OSError('package removal interrupted')
                with patch.object(snowluma_runtime, 'uninstall', side_effect=fail) as uninstall, \
                        patch.object(snowluma_runtime, 'metadata', return_value=remaining):
                    status = self.start_bridge()
                uninstall.assert_called_once()
                self.assertEqual(status['error'], 'OSError')
                self.assertEqual(status['state'], 'error')
                for key, value in remaining.items():
                    self.assertEqual(status[key], value)
                self.assertFalse(status['install_failed'])

    def test_cancelled_repair_clears_obsolete_versions(self):
        self.ready_host(installed=True)
        self.runtime._components['snowluma'].update(version='old', qq_version='old')
        self.runtime.control('snowluma', 'update')
        with patch.object(snowluma_runtime, 'ensure', side_effect=self.runtime.InstallationCancelled()):
            status = self.start_bridge()
        self.assertFalse(status['installed'])
        self.assertIsNone(status['version'])
        self.assertIsNone(status['qq_version'])
        self.assertEqual(status['state'], 'stopped')

    def test_plain_installed_start_verifies_metadata_without_installer(self):
        runtime = self.runtime
        self.ready_host(installed=True)
        self.select('kira', 'snowluma')
        self.assertTrue(runtime.control('snowluma', 'start'))
        process = Mock(pid=145)
        with patch.object(snowluma_runtime, 'metadata', return_value={
                'installed': True, 'version': snowluma_runtime.VERSION, 'qq_version': snowluma_runtime.QQ_VERSION}), \
                patch.object(snowluma_runtime, 'ensure') as ensure, \
                patch.object(snowluma_runtime, 'resume_program') as recover, \
                patch.object(snowluma_runtime, 'prepare_launch') as configure, \
                patch.object(runtime, '_check_panel_port'), \
                patch.object(runtime, '_spawn', return_value=(process, 'snowluma-fixture')):
            runtime._start_component('snowluma', '/fixture/native', self.root, self.home, {}, lambda: self.root,
                                     node_prepared=False)
        runtime._component_processes['snowluma']['log'].close()
        ensure.assert_not_called()
        recover.assert_called_once_with(self.root)
        configure.assert_called_once_with(self.home)
        self.assertTrue(self.status()['components']['snowluma']['installed'])


if __name__ == '__main__':
    unittest.main()
