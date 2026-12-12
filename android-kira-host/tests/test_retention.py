"""Retention rules confirmed on 2026-11-15 (plan R5C3): bounded logs, records and caches; user data untouched."""
import io
import json
import os
from pathlib import Path
import shutil
import sys
import tempfile
import threading
import time
import unittest
from unittest.mock import patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / 'runtime'))
import retention
import host_runtime as runtime
import snowluma_runtime as snow
from linux_installer import InstallationCancelled

MIB = 1024 * 1024


class RetentionTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.home = Path(self.temp.name) / 'files'
        self.state = self.home / 'linux-runtime'
        self.root = self.state / 'rootfs-0123456789abcdef'
        self.snowluma = self.state / 'snowluma'
        for path in (self.root / 'opt/KiraAI', self.home / 'kira-core', self.snowluma / 'downloads',
                     self.state / 'backups', self.state / 'panel-backups'):
            path.mkdir(parents=True)
        self.cancel = threading.Event()
        self.user_data = {self.home / 'kira-core/chat.db': b'chat', self.root / 'root/.config/QQ/login.db': b'qq',
                          self.state / 'backups/kira-20261115-120000-0000abcd.tar': b'backup',
                          self.root / 'opt/KiraAI/plugins/user.py': b'plugin'}
        for path, body in self.user_data.items():
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_bytes(body)

    def apply(self, **kwargs):
        return retention.apply(self.home, self.root, self.cancel, **kwargs)

    def assert_user_data_untouched(self):
        for path, body in self.user_data.items():
            self.assertEqual(path.read_bytes(), body)

    def big(self, path, size, fill=b'x'):
        path.write_bytes(fill * size)

    def test_logs_over_the_limit_rotate_and_keep_two_older_copies(self):
        log = self.state / 'kira.log'
        for generation in (b'1', b'2', b'3', b'4'):
            self.big(log, retention.LOG_LIMIT + 1, generation)
            self.apply()
        self.assertFalse(log.exists())
        self.assertEqual((self.state / 'kira.log.1').read_bytes()[:1], b'4')
        self.assertEqual((self.state / 'kira.log.2').read_bytes()[:1], b'3')
        self.assertFalse((self.state / 'kira.log.3').exists())
        small = self.state / 'snowluma.log'
        small.write_bytes(b'short log')
        self.apply()
        self.assertEqual(small.read_bytes(), b'short log')
        self.assert_user_data_untouched()

    def test_a_live_log_is_emptied_in_place_so_an_append_writer_keeps_working(self):
        log = self.state / 'kira.log'
        writer = log.open('ab', buffering=0)
        self.addCleanup(writer.close)
        writer.write(b'a' * (retention.LOG_LIMIT + 1))
        retention.truncate_log(log)
        writer.write(b'after')
        self.assertEqual(log.read_bytes(), b'after')
        self.assertEqual((self.state / 'kira.log.1').stat().st_size, retention.LOG_LIMIT + 1)

    def test_failed_live_copy_preserves_all_log_generations(self):
        log = self.state / 'kira.log'
        first = self.state / 'kira.log.1'
        second = self.state / 'kira.log.2'
        for path, data in ((log, b'abcdefgh'), (first, b'first'), (second, b'second')):
            path.write_bytes(data)
        original_open = Path.open

        class ShortRead(io.BufferedRandom):
            def read(self, size=-1):
                raise OSError('read failed during rotation')

        def open_log(path, mode='r', *args, **kwargs):
            if path == log and mode in ('rb', 'r+b'):
                return ShortRead(io.FileIO(path, 'r+'))
            return original_open(path, mode, *args, **kwargs)

        with (patch.object(retention, 'LOG_LIMIT', 4), patch.object(Path, 'open', open_log),
              self.assertRaisesRegex(OSError, 'read failed')):
            retention.truncate_log(log)
        self.assertEqual(log.read_bytes(), b'abcdefgh')
        self.assertEqual(first.read_bytes(), b'first')
        self.assertEqual(second.read_bytes(), b'second')
        self.assertCountEqual(self.state.glob('kira.log*'), (log, first, second))

    def test_live_rotation_defers_when_writer_appends_during_copy(self):
        log = self.state / 'kira.log'
        first = self.state / 'kira.log.1'
        log.write_bytes(b'abcdefgh')
        first.write_bytes(b'previous')
        original_open = Path.open

        class AppendingRead(io.BufferedRandom):
            def read(self, size=-1):
                data = super().read(size)
                if data and self.tell() == 8:
                    with original_open(log, 'ab', buffering=0) as writer:
                        writer.write(b'after')
                return data

        def open_log(path, mode='r', *args, **kwargs):
            if path == log and mode in ('rb', 'r+b'):
                return AppendingRead(io.FileIO(path, 'r+'))
            return original_open(path, mode, *args, **kwargs)

        with patch.object(retention, 'LOG_LIMIT', 4), patch.object(Path, 'open', open_log):
            self.assertEqual(retention.truncate_log(log), 0)
        self.assertEqual(log.read_bytes(), b'abcdefghafter')
        self.assertEqual(first.read_bytes(), b'previous')

    def test_cache_keeps_current_packages_and_resumable_parts_only(self):
        folder = self.snowluma / 'downloads'
        sl, qq = snow.cache_names()
        old = 'SnowLuma-v2.3.0-linux-x64-lite.tar.gz'
        keep = {sl, qq + '.part', 'notes.txt'}
        for name in keep | {old, old + '.part', 'linuxqq_3.2.34-53644_arm64.deb'}:
            (folder / name).write_bytes(b'test')
        report = self.apply(current=(sl, qq))
        self.assertEqual({item.name for item in folder.iterdir()}, keep)
        self.assertEqual(report['reclaimed_bytes']['snowluma_downloads'], 12)
        self.assert_user_data_untouched()

    def test_symlinked_cache_never_traverses_into_user_data(self):
        folder = self.snowluma / 'downloads'
        folder.rmdir()
        folder.symlink_to(self.home / 'kira-core')
        path = folder / 'linuxqq_3.2.34-53644_arm64.deb'
        path.write_bytes(b'user')
        self.apply(current=snow.cache_names())
        self.assertEqual(path.read_bytes(), b'user')

    def test_two_panel_backups_are_kept(self):
        for index in range(4):
            path = self.state / 'panel-backups' / ('%032x' % index)
            path.mkdir()
            (path / 'index.html').write_text('panel %d' % index)
            os.utime(path, (time.time() - 100 * index,) * 2)
        self.apply()
        self.assertEqual(sorted(p.name for p in (self.state / 'panel-backups').iterdir()), ['%032x' % 0, '%032x' % 1])

    def caches(self):
        apt = self.root / 'var/cache/apt/archives'
        (apt / 'partial').mkdir(parents=True)
        (apt / 'lock').write_bytes(b'')
        (apt / 'python3_3.11.deb').write_bytes(b'deb')
        (apt / 'partial/half.deb').write_bytes(b'half')
        pip = self.root / 'root/.cache/pip/http'; pip.mkdir(parents=True); (pip / 'wheel').write_bytes(b'wheel')
        npm = self.root / 'root/.npm/_cacache/content'; npm.mkdir(parents=True); (npm / 'blob').write_bytes(b'blob')
        return apt, pip, npm

    def test_package_caches_are_cleared_only_when_space_is_low(self):
        apt, pip, npm = self.caches()
        usage = shutil.disk_usage(self.root)
        plenty = usage._replace(free=retention.PACKAGE_CACHE_FREE * 2)
        with patch.object(retention.shutil, 'disk_usage', return_value=plenty):
            report = self.apply()
        self.assertFalse(report['package_caches_cleaned'])
        self.assertTrue((apt / 'python3_3.11.deb').exists() and (pip / 'wheel').exists() and (npm / 'blob').exists())
        low = usage._replace(free=retention.PACKAGE_CACHE_FREE - 1)
        with patch.object(retention.shutil, 'disk_usage', return_value=low):
            report = self.apply()
        self.assertTrue(report['package_caches_cleaned'])
        self.assertFalse((apt / 'python3_3.11.deb').exists() or (apt / 'partial/half.deb').exists())
        self.assertTrue((apt / 'lock').exists() and (apt / 'partial').is_dir())
        self.assertFalse((self.root / 'root/.cache/pip/http').exists() or (self.root / 'root/.npm/_cacache/content').exists())
        self.assert_user_data_untouched()

    def test_guest_tmp_drops_only_entries_untouched_for_a_week(self):
        tmp = self.root / 'tmp'
        old = time.time() - retention.GUEST_TMP_MAX_AGE - 3600
        profile = tmp / 'playwright_chromiumdev_profile-AbCd12'
        (profile / 'Default').mkdir(parents=True)
        (profile / 'Default/Cookies').write_bytes(b'x' * 4096)
        stale_lock = tmp / '.X99-lock'
        stale_lock.write_text('1234\n')
        cache = tmp / 'jieba.cache'
        cache.write_bytes(b'dictionary')
        busy = tmp / 'model-cache'
        (busy / 'part').mkdir(parents=True)
        (busy / 'part/weights.bin').write_bytes(b'w')
        outside = self.home / 'kira-core/chat.db'
        link = tmp / 'chat-link'
        link.symlink_to(outside)
        for path in (profile / 'Default/Cookies', profile / 'Default', profile, stale_lock, busy / 'part', busy, link):
            os.utime(path, (old, old), follow_symlinks=False)
        # The cache file and one file deep inside an old directory are recent, so both stay.
        report = self.apply()
        self.assertEqual(sorted(path.name for path in tmp.iterdir()), ['jieba.cache', 'model-cache'])
        self.assertTrue((busy / 'part/weights.bin').is_file())
        self.assertEqual(sorted(item['name'] for item in report['removed'] if item['kind'] == 'guest_tmp'),
                         ['.X99-lock', 'chat-link', 'playwright_chromiumdev_profile-AbCd12'])
        self.assertGreaterEqual(report['reclaimed_bytes']['guest_tmp'], 4096)
        self.assert_user_data_untouched()

    def test_guest_tmp_unlinks_special_files_and_keeps_going_past_a_failure(self):
        tmp = self.root / 'tmp'
        tmp.mkdir()
        old = time.time() - retention.GUEST_TMP_MAX_AGE - 3600
        # A FIFO takes the same non-directory path as a stale X socket (rmtree would refuse both).
        os.mkfifo(tmp / 'X0')
        stuck, later = tmp / 'a-stuck', tmp / 'b-later'
        stuck.write_text('s')
        later.write_text('l')
        for path in (tmp / 'X0', stuck, later):
            os.utime(path, (old, old), follow_symlinks=False)
        real_unlink = Path.unlink
        def unlink(path, *args, **kwargs):
            if path.name == 'a-stuck':
                raise PermissionError('read-only')
            return real_unlink(path, *args, **kwargs)
        with patch.object(Path, 'unlink', unlink):
            report = self.apply()
        self.assertEqual([path.name for path in tmp.iterdir()], ['a-stuck'])
        self.assertIn({'kind': 'guest_tmp', 'name': 'a-stuck', 'reason': 'not removable'}, report['kept_for_review'])
        self.assertEqual(report['errors'], [])

    def test_one_failing_category_does_not_stop_the_others_and_cancellation_stops_all(self):
        for index in range(4):
            path = self.state / 'panel-backups' / ('%032x' % index)
            path.mkdir()
            os.utime(path, (time.time() - 100 * index,) * 2)
        with patch.object(retention, '_logs', side_effect=PermissionError('locked')):
            report = self.apply()
        self.assertEqual(report['errors'], [{'kind': 'logs', 'error': 'PermissionError'}])
        self.assertEqual(len(list((self.state / 'panel-backups').iterdir())), 2)
        self.cancel.set()
        with self.assertRaises(InstallationCancelled):
            self.apply()
        self.assertTrue(json.loads((self.state / retention.REPORT).read_text())['errors'])

    def test_host_startup_keeps_baseline_downloads_when_nothing_is_installed(self):
        downloads = self.snowluma / 'downloads'
        (downloads / snow.cache_names()[0]).write_bytes(b'baseline')
        (downloads / 'SnowLuma-v2.3.0-linux-x64-lite.tar.gz').write_bytes(b'superseded')
        with patch.object(runtime, '_cancel', self.cancel):
            runtime._apply_retention(self.home, self.root)
        self.assertTrue((downloads / snow.cache_names()[0]).exists())
        self.assertFalse((downloads / 'SnowLuma-v2.3.0-linux-x64-lite.tar.gz').exists())
        with patch.object(retention, 'apply', side_effect=RuntimeError('unexpected')), patch.object(runtime, '_cancel', self.cancel):
            runtime._apply_retention(self.home, self.root)
        self.assertEqual(json.loads((self.state / retention.REPORT).read_text())['errors'][0]['error'], 'RuntimeError')
        self.assert_user_data_untouched()


if __name__ == '__main__': unittest.main()
