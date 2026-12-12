"""Host behaviour that keeps community plugins working inside the phone guest."""
import io
import json
import os
from pathlib import Path
import sys
import tempfile
import unittest
from unittest.mock import patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / 'runtime'))
import guest_packages
import host_runtime as runtime
import kira_backups
from program_data import link_program_data


class ProgramDataLinkTests(unittest.TestCase):
    def setUp(self):
        self.temporary = tempfile.TemporaryDirectory()
        base = Path(self.temporary.name)
        self.program = base / 'rootfs/opt/KiraAI'
        self.program.mkdir(parents=True)
        self.data = base / 'kira-core'
        self.data.mkdir()

    def tearDown(self):
        self.temporary.cleanup()

    def link(self):
        return link_program_data(self.program, self.data, '/var/lib/kira', now=lambda: 0)

    def test_creates_guest_absolute_link_once(self):
        self.assertEqual(self.link()['state'], 'linked')
        self.assertEqual(os.readlink(self.program / 'data'), '/var/lib/kira')
        self.assertEqual(self.link(), {'state': 'unchanged'})

    def test_misplaced_plugin_files_merge_without_overwriting_user_data(self):
        stray = self.program / 'data'
        (stray / 'files/arxiv_pdf').mkdir(parents=True)
        (stray / 'files/arxiv_pdf/paper.pdf').write_bytes(b'pdf')
        (stray / 'temp').mkdir()
        (stray / 'temp/conflict.txt').write_text('stray copy')
        (stray / 'plugins/fake').mkdir(parents=True)
        (stray / 'plugins/fake/main.py').write_text('never loaded')
        (stray / 'escape').symlink_to('/etc')
        (self.data / 'temp').mkdir()
        (self.data / 'temp/conflict.txt').write_text('user data')
        (self.data / 'plugins').mkdir()

        report = self.link()

        self.assertEqual((self.data / 'files/arxiv_pdf/paper.pdf').read_bytes(), b'pdf')
        self.assertEqual((self.data / 'temp/conflict.txt').read_text(), 'user data')
        self.assertTrue((self.data / 'escape').is_symlink())
        self.assertFalse((self.data / 'plugins/fake').exists())
        leftover = self.program / report['leftover']
        self.assertEqual((leftover / 'temp/conflict.txt').read_text(), 'stray copy')
        self.assertEqual((leftover / 'plugins/fake/main.py').read_text(), 'never loaded')
        self.assertFalse((leftover / 'files').exists())
        self.assertEqual(os.readlink(self.program / 'data'), '/var/lib/kira')

    def test_legacy_data_cannot_supply_upstream_credentials_or_plugin_sources(self):
        stray = self.program / 'data'
        stray.mkdir()
        for name in ('.jwt_secret', 'telemetry_config.json', 'plugin_src/index.json', 'plugin_data/demo/cache'):
            path = stray / name
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_text('legacy')
        report = self.link()
        for name in ('.jwt_secret', 'telemetry_config.json', 'plugin_src/index.json'):
            self.assertFalse((self.data / name).exists())
            self.assertEqual((self.program / report['leftover'] / name).read_text(), 'legacy')
        self.assertEqual((self.data / 'plugin_data/demo/cache').read_text(), 'legacy')

    def test_fully_merged_directory_leaves_nothing_aside(self):
        (self.program / 'data/temp').mkdir(parents=True)
        (self.program / 'data/temp/a.txt').write_text('a')
        report = self.link()
        self.assertIsNone(report['leftover'])
        self.assertEqual(report['moved'], 1)
        self.assertEqual(sorted(path.name for path in self.program.iterdir()), ['data'])

    def test_wrong_link_and_plain_file_are_replaced_safely(self):
        (self.program / 'data').symlink_to('/somewhere/else')
        self.assertEqual(self.link()['state'], 'linked')
        self.assertEqual(os.readlink(self.program / 'data'), '/var/lib/kira')
        (self.program / 'data').unlink()
        (self.program / 'data').write_text('a file a plugin created')
        report = self.link()
        self.assertEqual((self.program / report['leftover']).read_text(), 'a file a plugin created')

    def test_backup_rules_accept_the_link(self):
        kira_backups._check_link(('data',), '/var/lib/kira')


class GuestPackageTests(unittest.TestCase):
    def setUp(self):
        self.temporary = tempfile.TemporaryDirectory()
        self.plugins = Path(self.temporary.name) / 'plugins'
        self.plugins.mkdir()

    def tearDown(self):
        self.temporary.cleanup()

    def plugin(self, name, files):
        folder = self.plugins / name
        for relative, content in files.items():
            (folder / relative).parent.mkdir(parents=True, exist_ok=True)
            (folder / relative).write_text(content)

    def test_fonts_always_and_browser_only_when_a_plugin_needs_it(self):
        self.plugin('plain', {'main.py': 'import json\n# uses playwright later maybe\n'})
        packages, reasons = guest_packages.builtin(self.plugins)
        self.assertEqual(packages, list(guest_packages.FONT_PACKAGES))
        self.assertEqual(reasons, ['fonts'])
        self.plugin('daily', {'requirements.txt': 'aiohttp\nplaywright>=1.40\n'})
        self.plugin('pixiv', {'tools/render.py': 'async def go():\n    from playwright.async_api import async_playwright\n'})
        packages, reasons = guest_packages.builtin(self.plugins)
        self.assertIn('libnss3', packages)
        self.assertIn('fonts-noto-color-emoji', packages)
        self.assertEqual(reasons[1], 'browser:daily,pixiv')

    def test_pip_includes_are_relative_bounded_and_stay_inside_plugin(self):
        self.plugin('nested', {'requirements.txt': '-r deps/base.txt\n',
                               'deps/base.txt': '--requirement=browser.txt # optional UI\n',
                               'deps/browser.txt': '-r base.txt\nplaywright[extra]>=1.40\n'})
        self.plugin('other', {'requirements.txt': '-r ../nested/deps/browser.txt\n-r linked/browser.txt\n'})
        (self.plugins / 'other/linked').symlink_to(self.plugins / 'nested/deps', target_is_directory=True)
        self.plugin('cycle', {'requirements.txt': '-r requirements.txt\n'})
        self.assertEqual(guest_packages.browser_plugins(self.plugins), ['nested'])

    def test_browser_names_match_packages_and_imports_not_unrelated_distributions(self):
        self.plugin('unrelated', {'requirements.txt': 'selenium-wireless-demo\n'})
        self.plugin('driver', {'main.py': 'import undetected_chromedriver as uc\n'})
        self.plugin('bom', {'requirements.txt': '\ufeffPlaywright==1.50\n'})
        self.assertEqual(guest_packages.browser_plugins(self.plugins), ['bom', 'driver'])

    def test_damaged_package_marker_is_a_cache_miss(self):
        for value in (None, 5, 'fonts', [{}], ['ok', None]):
            with self.subTest(value=value):
                (self.plugins / guest_packages.MARKER).write_text(json.dumps({'packages': value}))
                self.assertEqual(guest_packages.installed(self.plugins), set())

    def test_user_packages_are_validated(self):
        self.assertEqual(guest_packages.user_packages({'KIRA_HOST_APT_PACKAGES': 'ffmpeg, sox  ffmpeg'}),
                         ['ffmpeg', 'sox'])
        for bad in ('ffmpeg;rm', '-oDebug::x=1', 'A' * 70, ' '.join(['pkg%d' % n for n in range(40)])):
            with self.subTest(bad=bad[:20]), self.assertRaises(guest_packages.PackageListError):
                guest_packages.user_packages({'KIRA_HOST_APT_PACKAGES': bad})

    def test_marker_tracks_what_is_still_missing(self):
        root = Path(self.temporary.name)
        self.assertEqual(guest_packages.missing(root, ['a', 'b']), ['a', 'b'])
        guest_packages.record(root, ['a'])
        self.assertEqual(guest_packages.missing(root, ['a', 'b']), ['b'])


class ExtraPackageInstallTests(unittest.TestCase):
    def setUp(self):
        self.temporary = tempfile.TemporaryDirectory()
        self.home = Path(self.temporary.name)
        self.root = self.home / 'guest'
        (self.root / 'etc').mkdir(parents=True)
        self.log = io.BytesIO()
        runtime._cancel.clear()

    def tearDown(self):
        runtime._cancel.clear()
        self.temporary.cleanup()

    def install(self, command=None):
        with patch.object(runtime, '_command', side_effect=command) as run, patch.object(runtime, 'state'):
            result = runtime._install_extra_packages('/lib', self.root, self.home, {}, self.log)
        return result, [call.args[4] for call in run.call_args_list]

    def online(self):
        (self.root / 'etc/resolv.conf').write_text('nameserver 223.5.5.5\n')

    def test_offline_start_skips_without_running_apt(self):
        result, commands = self.install()
        self.assertEqual(result['state'], 'offline')
        self.assertEqual(commands, [])

    def test_success_records_packages_and_later_starts_do_nothing(self):
        self.online()
        result, commands = self.install()
        self.assertEqual(result['state'], 'installed')
        self.assertEqual(commands[0][-1], 'update')
        self.assertEqual(commands[1], ['/usr/bin/dpkg', '--configure', '-a'])
        self.assertEqual(commands[2][-len(guest_packages.FONT_PACKAGES):], list(guest_packages.FONT_PACKAGES))
        self.assertEqual(self.install(), ({'state': 'ready'}, []))

    def test_failure_does_not_raise_and_backs_off(self):
        self.online()
        result, _ = self.install(RuntimeError('Linux bootstrap command failed with exit code 100'))
        self.assertEqual(result['state'], 'failed')
        result, commands = self.install()
        self.assertEqual(result['state'], 'deferred')
        self.assertEqual(commands, [])
        self.assertIn(b'failed (RuntimeError)', self.log.getvalue())

    def test_optional_cache_write_failure_does_not_block_start_or_user_packages(self):
        self.online()
        self.user_list('ffmpeg')
        with patch.object(guest_packages, 'record', side_effect=OSError('read only')):
            result, commands = self.install()
        self.assertEqual(result['state'], 'failed')
        self.assertEqual(commands[-1][-1], 'ffmpeg')
        self.assertIn(b'cache', self.log.getvalue())

    def test_unreadable_plugin_directory_does_not_block_fonts_or_start(self):
        self.online()
        with patch.object(guest_packages, 'browser_plugins', side_effect=PermissionError('unreadable')):
            result, commands = self.install()
        self.assertEqual(result['state'], 'failed')
        self.assertIn('fontconfig', commands[-1])
        self.assertIn(b'plugin scan failed', self.log.getvalue())

    def test_installed_browser_libraries_do_not_require_another_source_scan(self):
        guest_packages.record(self.root, guest_packages.FONT_PACKAGES + guest_packages.BROWSER_PACKAGES)
        with patch.object(guest_packages, 'browser_plugins', side_effect=AssertionError('unnecessary scan')):
            self.assertEqual(self.install(), ({'state': 'ready'}, []))

    def test_unsafe_cleanup_and_cancel_still_propagate(self):
        self.online()
        for error in (runtime.ProcessCleanupError('still owned'), runtime.InstallationCancelled('stop')):
            with self.subTest(error=type(error).__name__), self.assertRaises(type(error)):
                self.install(error)

    def user_list(self, value):
        state = runtime.RuntimePaths(self.home).state
        state.mkdir(parents=True, exist_ok=True)
        (state / 'environment.json').write_text(json.dumps({'KIRA_HOST_APT_PACKAGES': value}))

    def test_invalid_user_list_is_reported_and_builtin_packages_still_install(self):
        self.user_list('ffmpeg;reboot')
        self.online()
        result, commands = self.install()
        self.assertEqual(result['state'], 'invalid')
        installs = [command for command in commands if 'install' in command]
        self.assertEqual(len(installs), 1)
        self.assertEqual(installs[0][-len(guest_packages.FONT_PACKAGES):], list(guest_packages.FONT_PACKAGES))
        self.assertFalse(any('ffmpeg' in part for command in commands for part in command))
        self.assertEqual(guest_packages.missing(self.root, guest_packages.FONT_PACKAGES), [])

    def test_unknown_user_package_does_not_hold_back_builtin_packages(self):
        self.user_list('ffmpeg no-such-package')
        self.online()
        def apt(native_dir, root, home, environment, command, log, **options):
            if 'no-such-package' in command:
                raise RuntimeError('Linux bootstrap command failed with exit code 100')
        result, commands = self.install(apt)
        self.assertEqual(result['state'], 'failed')
        self.assertEqual([command[-1] for command in commands], ['update', '-a', 'fontconfig', 'no-such-package'])
        self.assertEqual(guest_packages.missing(self.root, guest_packages.FONT_PACKAGES), [])
        # Next start: only the user's batch is still missing, and it waits out its own window.
        result, commands = self.install()
        self.assertEqual((result['state'], commands), ('deferred', []))
        self.user_list('ffmpeg')
        result, commands = self.install()
        self.assertEqual(result['state'], 'installed')
        self.assertEqual(commands[-1][-1], 'ffmpeg')


class ListenerAndProcTests(unittest.TestCase):
    def setUp(self):
        self.temporary = tempfile.TemporaryDirectory()
        self.home = Path(self.temporary.name)
        self.state = runtime.RuntimePaths(self.home).state
        self.state.mkdir(parents=True)

    def tearDown(self):
        self.temporary.cleanup()

    def configure(self, value=None):
        if value is not None:
            (self.state / 'environment.json').write_text(json.dumps({'KIRA_WEBUI_HOST': value}))
        runtime._configure_webui(self.home)
        log = io.BytesIO()
        runtime._note_webui_host(self.home, log)
        config = json.loads((self.home / 'kira-core/webui.json').read_text())
        return config['host'], config['port'], log.getvalue()

    def test_panel_stays_on_loopback_unless_user_opts_in(self):
        self.assertEqual(self.configure(), ('127.0.0.1', 5267, b''))
        self.assertEqual(self.configure('0.0.0.0'), ('0.0.0.0', 5267, b''))
        host, port, log = self.configure('192.168.1.5')
        self.assertEqual((host, port), ('127.0.0.1', 5267))
        self.assertIn(b'Ignored KIRA_WEBUI_HOST', log)

    def test_stand_ins_only_for_unreadable_proc_files(self):
        proc = self.home / 'fake-proc'
        proc.mkdir()
        for name in ('uptime', 'version', 'vmstat'):
            (proc / name).write_text('readable')
        overlays = dict((guest, physical) for physical, guest in runtime._proc_stand_ins(self.home, proc))
        self.assertEqual(sorted(overlays), ['/proc/loadavg', '/proc/stat'])
        stat = overlays['/proc/stat'].read_text().splitlines()
        self.assertTrue(stat[0].startswith('cpu ') and len(stat[0].split()) == 11)
        self.assertTrue(any(line.startswith('btime ') and int(line.split()[1]) > 0 for line in stat))
        self.assertEqual(overlays['/proc/loadavg'].read_text().split()[3], '1/1')

    def test_guest_argv_binds_stand_ins_after_proc_and_prefers_wheels(self):
        stand_in = self.state / 'proc/stat'
        with patch.object(runtime, '_proc_stand_ins', return_value=[(stand_in, '/proc/stat')]):
            argv = runtime._guest_argv('/apk/lib', self.home / 'guest', self.home, ['true'], 'run')
        self.assertLess(argv.index('/proc'), argv.index(str(stand_in) + ':/proc/stat'))
        self.assertIn('PIP_PREFER_BINARY=1', argv)


if __name__ == '__main__':
    unittest.main()
