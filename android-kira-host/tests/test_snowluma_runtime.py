"""SnowLuma installs beside legacy data and uses the existing host lifecycle."""
import hashlib
import io
import json
from pathlib import Path
import sys
import tarfile
import tempfile
import threading
import unittest
from unittest.mock import Mock, patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / 'runtime'))
import host_runtime as host
from linux_installer import Artifact, InstallationCancelled
import snowluma_runtime as snow


class SnowLumaTests(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.home = Path(temp.name)
        self.state = self.home / 'linux-runtime'
        self.root = self.state / 'rootfs-fixture'
        self.root.mkdir(parents=True)
        self.program = self.root / snow.PROGRAM.lstrip('/')
        self.cancel = threading.Event()
        self.log = io.BytesIO()
        self.addCleanup(self.log.close)
        self.publish = Mock()
        self.archive = self.home / 'fixture.tar'
        self.deb = self.home / 'fixture.deb'
        self.deb.write_bytes(b'fixture')
        self.write_guest(snow.NODE, b'node')
        self.legacy = self.write_guest('/root/Napcat/settings.json', b'old bridge')
        self.arch = patch.object(snow, '_arch', return_value='amd64')
        self.arch.start()
        self.addCleanup(self.arch.stop)
        self.write_archive()

    def write_guest(self, path, content):
        target = self.root / path.lstrip('/')
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_bytes(content)
        return target

    def write_archive(self, missing=None):
        with tarfile.open(self.archive, 'w') as tar:
            for name in ('index.mjs', 'check-node-version.cjs', 'client/index.html',
                         'native/snowluma-linux-x64.node', 'native/snowluma-linux-x64.so',
                         'native/websocket-linux-x64.node'):
                if name == missing:
                    continue
                member = tarfile.TarInfo(name)
                member.size = 1
                tar.addfile(member, io.BytesIO(b'x'))

    def artifacts(self):
        return tuple(Artifact(path.name, 'https://example.invalid/' + path.name,
                              hashlib.sha256(path.read_bytes()).hexdigest(), path.stat().st_size)
                     for path in (self.archive, self.deb))

    def install(self, *, updating=False):
        def command(argv, log):
            if argv[:2] == ['/usr/bin/apt-get', '-o'] and 'install' in argv:
                self.write_guest(snow.QQ, b'qq')
                self.write_guest('/usr/share/novnc/vnc.html', b'viewer')

        with (patch.object(snow, '_artifacts', return_value=self.artifacts()),
              patch.object(snow, '_get', side_effect=[self.archive, self.state / 'snowluma/downloads/fixture.deb']) as get,
              patch.object(snow, 'require_space'),
              patch.object(snow, 'unpack_rootfs', wraps=snow.unpack_rootfs)):
            outcome = snow.ensure(self.root, self.home, command, self.log, self.cancel, self.publish, updating=updating)
        return outcome, get

    def test_install_repairs_pinned_program_and_preserves_both_profiles(self):
        outcome, downloads = self.install()
        self.assertEqual(downloads.call_count, 2)
        self.assertEqual(outcome, {'installed': True, 'version': snow.VERSION, 'qq_version': snow.QQ_VERSION})
        self.assertEqual((self.program / 'config').readlink().as_posix(), snow.STATE_GUEST + '/config')
        profile = self.state / 'snowluma/qq-home/.config/QQ'
        profile.mkdir(parents=True)
        (profile / 'login.db').write_bytes(b'login state')
        config = self.state / 'snowluma/config/onebot_1.json'
        config.write_bytes(b'onebot state')
        outcome, downloads = self.install(updating=True)
        self.assertTrue(outcome['installed'])
        self.assertEqual(downloads.call_count, 2)
        self.assertEqual(config.read_bytes(), b'onebot state')
        self.assertEqual((profile / 'login.db').read_bytes(), b'login state')
        self.assertEqual(self.legacy.read_bytes(), b'old bridge')

    def test_unknown_directory_is_never_overwritten_or_removed(self):
        private = self.write_guest('/opt/SnowLuma/config/local.json', b'custom')
        command = Mock()
        with self.assertRaises(snow.SetupError):
            self.install()
        with self.assertRaises(snow.SetupError):
            snow.uninstall(self.root, command, self.log, self.cancel)
        command.assert_not_called()
        self.assertEqual(private.read_bytes(), b'custom')

    def test_missing_binding_is_repaired_and_unmanaged_config_is_preserved(self):
        self.install()
        link = self.program / 'config'
        link.unlink()
        self.assertFalse(snow.metadata(self.root)['installed'])
        self.install()
        self.assertTrue(link.is_symlink())
        link.unlink()
        link.mkdir()
        (link / 'user').write_bytes(b'settings')
        with self.assertRaises(snow.SetupError):
            self.install(updating=True)
        self.assertEqual((link / 'user').read_bytes(), b'settings')

    def test_malformed_optional_bridge_cannot_block_kira(self):
        self.program.symlink_to(self.home)
        self.assertFalse(snow.metadata(self.root)['installed'])

    def test_cancelled_uninstall_does_not_call_dpkg(self):
        self.install()
        command = Mock()
        self.cancel.set()
        with self.assertRaises(InstallationCancelled):
            snow.uninstall(self.root, command, self.log, self.cancel)
        command.assert_not_called()
        self.assertTrue(snow.metadata(self.root)['installed'])

    def test_incomplete_archive_does_not_replace_installed_program(self):
        self.install()
        self.write_archive(missing='index.mjs')
        with self.assertRaisesRegex(snow.SetupError, '缺少运行文件'):
            self.install(updating=True)
        self.assertTrue(snow.metadata(self.root)['installed'])
        self.assertEqual(list(self.program.parent.glob('SnowLuma.stage-*')), [])

    def test_repair_recovers_a_previous_program_after_interrupted_switch(self):
        self.install()
        previous = self.program.with_name('SnowLuma.previous')
        self.program.rename(previous)
        outcome, downloads = self.install()
        self.assertTrue(outcome['installed'])
        downloads.assert_not_called()
        self.assertFalse(previous.exists())

    def test_missing_program_file_triggers_repair_instead_of_false_success(self):
        self.install()
        for relative in ('client/index.html', 'check-node-version.cjs', 'native/snowluma-linux-x64.node',
                         'native/snowluma-linux-x64.so', 'native/websocket-linux-x64.node'):
            with self.subTest(relative=relative):
                path = self.program / relative
                path.write_bytes(b'')
                self.assertFalse(snow.metadata(self.root)['installed'])
                result, downloads = self.install()
                self.assertTrue(result['installed'])
                self.assertEqual(downloads.call_count, 2)
                self.assertGreater(path.stat().st_size, 0)

    def test_missing_websocket_binary_never_displaces_working_install(self):
        self.install()
        self.write_archive(missing='native/websocket-linux-x64.node')
        with self.assertRaisesRegex(snow.SetupError, '缺少运行文件'):
            self.install(updating=True)
        self.assertTrue(snow.metadata(self.root)['installed'])

    def test_start_after_interrupted_switch_reuses_previous_without_downloading(self):
        self.install()
        previous = self.program.with_name('SnowLuma.previous')
        self.program.rename(previous)
        self.assertTrue(snow.metadata(self.root)['installed'])
        self.assertFalse(self.program.exists(), 'reading metadata must not modify the guest')
        snow.resume_program(self.root)
        self.assertTrue((self.program / 'index.mjs').is_file())
        self.assertFalse(previous.exists())
        self.assertTrue(snow.metadata(self.root)['installed'])

    def test_unverified_previous_cannot_replace_existing_program(self):
        self.install()
        previous = self.program.with_name('SnowLuma.previous')
        self.program.rename(previous)
        (previous / 'config').unlink()
        (previous / 'config').mkdir()
        important = previous / 'config/user.json'
        important.write_bytes(b'private')
        self.assertFalse(snow.metadata(self.root)['installed'])
        with self.assertRaises(snow.SetupError):
            snow.resume_program(self.root)
        self.assertEqual(important.read_bytes(), b'private')
        self.assertFalse(self.program.exists())

    def test_interrupted_update_does_not_leave_an_uninstall_resurrection(self):
        self.install()
        previous = self.program.with_name('SnowLuma.previous')
        self.program.rename(previous)
        from shutil import copytree
        copytree(previous, self.program, symlinks=True)
        snow.uninstall(self.root, Mock(), self.log, self.cancel)
        self.assertFalse(previous.exists())
        self.assertFalse(self.program.exists())
        self.assertFalse(snow.metadata(self.root)['installed'])

    def test_cleanup_error_after_swap_keeps_repair_available(self):
        self.install()
        with patch.object(snow.shutil, 'rmtree', side_effect=OSError('cleanup failed')):
            outcome, _ = self.install(updating=True)
        self.assertTrue(outcome['installed'])
        self.assertFalse(self.program.with_name('SnowLuma.previous').exists())
        self.assertTrue(self.install(updating=True)[0]['installed'])

    def test_ready_requires_both_expected_web_surfaces(self):
        with patch.object(snow, 'request', side_effect=[(200, b'<title>unrelated</title>')]) as request:
            self.assertFalse(snow.ready(100))
            request.assert_called_once()
        with patch.object(snow, 'request', side_effect=[(200, b'<title>SnowLuma'), (503, b'')]):
            self.assertFalse(snow.ready(100))
        with patch.object(snow, 'request', side_effect=[(200, b'<title>SnowLuma'), (200, b'<title>noVNC')]) as request:
            self.assertTrue(snow.ready(100))
            self.assertEqual([call.args[0] for call in request.call_args_list], [snow.PANEL_PORT, snow.SCREEN_PORT])
            self.assertTrue(all(call.kwargs['deadline'] == 100 for call in request.call_args_list))

    def test_passwords_are_private_stable_and_never_in_the_launch_arguments(self):
        snow.prepare_launch(self.home)
        command = snow.official_command()
        for component in ('snowluma', 'qq-screen'):
            path = self.state / ('initial-' + component + '-token.json')
            password = json.loads(path.read_text())['token']
            self.assertNotIn(password, ' '.join(command))
            self.assertEqual(path.stat().st_mode & 0o777, 0o600)
            snow.prepare_launch(self.home)
            self.assertEqual(json.loads(path.read_text())['token'], password)
        self.assertIn('unset SNOWLUMA_ACCEPT_EULA SNOWLUMA_ACCEPT_PRIVACY', command[2])
        self.assertNotIn('-ac ', command[2])

    def test_uninstall_requires_a_new_one_shot_request_and_preserves_profile(self):
        self.install()
        snow.prepare_launch(self.home)
        request = self.state / host._UNINSTALL_REQUEST
        profile = self.state / 'snowluma/qq-home'
        command = Mock()
        with (patch.object(host, 'state'), patch.object(host, '_component_state') as status,
              patch.object(host, '_operation_cancel', self.cancel)):
            for payload in (None, {'schema': 'napcat-uninstall-request/v1', 'delete_qq_data': True}):
                if payload is not None:
                    request.write_text(json.dumps(payload))
                with self.assertRaises(snow.SetupError):
                    host._uninstall_snowluma(self.root, self.home, command, self.log)
                self.assertFalse(request.exists())
                command.assert_not_called()
            request.write_text('{"schema":"snowluma-uninstall-request/v1"}')
            host._uninstall_snowluma(self.root, self.home, command, self.log)
            status.assert_called_once()
            self.assertFalse(status.call_args.kwargs['installed'])
        command.assert_called_once_with(['/usr/bin/dpkg', '--remove', 'linuxqq'], self.log)
        self.assertFalse(self.program.exists())
        self.assertTrue(profile.is_dir())
        self.assertEqual(self.legacy.read_bytes(), b'old bridge')

    def test_transfer_progress_is_coalesced_and_cannot_finish_before_checksum(self):
        artifact = Artifact('sample.zip', 'https://example.com/sample.zip', 'a' * 64, 100)
        def transfer(artifact, cache, cancel, progress, **kwargs):
            for done in range(1, 101):
                progress(done, 100)
            raise ValueError('broken SHA256')

        with (patch.object(snow, 'download', side_effect=transfer),
              patch.object(snow.time, 'monotonic', return_value=10.0),
              self.assertRaisesRegex(ValueError, 'SHA256')):
            snow._get(artifact, self.home, self.cancel, self.publish)
        events = [call.kwargs for call in self.publish.call_args_list]
        self.assertEqual(len(events), 4)
        self.assertFalse(any(event['transfer_complete'] for event in events))
        self.assertEqual(events[-2]['transfer_done_bytes'], 100)
        self.assertTrue(events[-2]['transfer_active'])
        self.assertFalse(events[-1]['transfer_active'])

    def test_transfer_progress_reports_bytes_actual_increment_speed_and_closes_on_cancel(self):
        artifact = Artifact('sample.zip', 'https://example.com/sample.zip', 'a' * 64, 100)
        def transfer(artifact, cache, cancel, progress, **kwargs):
            progress(20, 100)
            progress(60, 100)
            raise InstallationCancelled('cancelled')
        with patch.object(snow, 'download', side_effect=transfer), \
                patch.object(snow.time, 'monotonic', side_effect=[10.0, 11.0]):
            with self.assertRaises(InstallationCancelled):
                snow._get(artifact, self.home, self.cancel, self.publish)
        events = self.publish.call_args_list
        self.assertTrue(all(call.args[2] is None for call in events))
        measured = events[-2].kwargs
        self.assertEqual((measured['transfer_done_bytes'], measured['transfer_total_bytes']), (60, 100))
        self.assertEqual(measured['transfer_bytes_per_second'], 40.0)
        self.assertEqual(measured['transfer_percent'], 60.0)
        self.assertFalse(events[-1].kwargs['transfer_active'])
        self.assertFalse(events[-1].kwargs['transfer_complete'])


if __name__ == '__main__':
    unittest.main()
