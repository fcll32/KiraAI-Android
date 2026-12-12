import hashlib
import io
from pathlib import Path
import ssl
import sys
import tempfile
import threading
import unittest
from unittest.mock import patch
from urllib.error import HTTPError

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / 'runtime'))
from domestic_sources import APT_SOURCES, PIP_INDEX_URL, NPM_REGISTRY, download_urls
import linux_installer as installer
from linux_installer import Artifact, download


class Reply(io.BytesIO):
    def __init__(self, body, url, status=200, headers=None):
        super().__init__(body)
        self.url, self.status, self.headers = url, status, headers or {}
    def geturl(self): return self.url


class DomesticSourceTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.cache = Path(self.temp.name)
        self.cancel = threading.Event()
        self.url = 'https://github.com/xxynet/SnowLuma/releases/download/v2.4.3/SnowLuma-v2.4.3-linux-arm64-lite.tar.gz'
        self.body = b'abcdef'
        self.artifact = Artifact('shell.zip', self.url, hashlib.sha256(self.body).hexdigest(), len(self.body))

    def test_domestic_defaults_keep_https_and_debian_signature_verification(self):
        self.assertEqual(APT_SOURCES.count('Signed-By: /usr/share/keyrings/debian-archive-keyring.gpg'), 2)
        self.assertIn('https://mirrors.tuna.tsinghua.edu.cn/debian-security', APT_SOURCES)
        self.assertEqual(PIP_INDEX_URL, 'https://pypi.tuna.tsinghua.edu.cn/simple')
        self.assertEqual(NPM_REGISTRY, 'https://registry.npmmirror.com')
        self.assertNotIn('trusted=yes', APT_SOURCES)

    def test_only_known_public_artifacts_are_forwarded(self):
        self.assertEqual(download_urls(self.url)[-1], self.url)
        unknown = 'https://example.test/private?token=not-forwarded'
        self.assertEqual(download_urls(unknown), (unknown,))
        node = 'https://nodejs.org/download/release/v24.22.2/node-v24.22.2-linux-arm64.tar.xz'
        self.assertTrue(download_urls(node)[0].startswith('https://npmmirror.com/'))

    def test_mirror_failure_resumes_from_official_without_changing_artifact_identity(self):
        (self.cache / 'shell.zip.part').write_bytes(b'ab')
        requests = []
        def opener(request, **kwargs):
            requests.append(request.full_url)
            if request.full_url != self.url:
                raise HTTPError(request.full_url, 404, 'unavailable mirror', None, None)
            self.assertEqual(request.get_header('Range'), 'bytes=2-')
            return Reply(b'cdef', self.url, 206, {'Content-Range': 'bytes 2-5/6'})
        result = download(self.artifact, self.cache, self.cancel, opener=opener)
        self.assertEqual(result.read_bytes(), self.body)
        self.assertEqual(requests, list(download_urls(self.url)))
        self.assertEqual(self.artifact.url, self.url)

    def test_short_response_retries_from_bytes_already_written(self):
        requests = []
        def opener(request, **kwargs):
            requests.append(request.get_header('Range'))
            if len(requests) == 1:
                return Reply(b'ab', request.full_url)
            return Reply(b'cdef', request.full_url, 206, {'Content-Range': 'bytes 2-5/6'})

        with patch.object(self.cancel, 'wait', return_value=False) as wait:
            target = download(self.artifact, self.cache, self.cancel, opener=opener)
        wait.assert_called_once_with(1)
        self.assertEqual(requests, [None, 'bytes=2-'])
        self.assertEqual(target.read_bytes(), self.body)

    def test_cancel_during_retry_wait_preserves_prefix_for_the_next_start(self):
        requests = []
        def opener(request, **kwargs):
            requests.append(request.get_header('Range'))
            if len(requests) == 1:
                return Reply(b'ab', request.full_url)
            return Reply(b'cdef', request.full_url, 206, {'Content-Range': 'bytes 2-5/6'})
        def cancel_during_wait(seconds):
            self.cancel.set()
            return True

        with (patch.object(self.cancel, 'wait', side_effect=cancel_during_wait),
              self.assertRaises(installer.InstallationCancelled)):
            download(self.artifact, self.cache, self.cancel, opener=opener)
        self.assertEqual(requests, [None])
        self.assertEqual((self.cache / 'shell.zip.part').read_bytes(), b'ab')
        self.cancel.clear()
        target = download(self.artifact, self.cache, self.cancel, opener=opener)
        self.assertEqual(requests, [None, 'bytes=2-'])
        self.assertEqual(target.read_bytes(), self.body)

    def test_empty_response_that_ignores_range_keeps_the_existing_partial(self):
        partial = self.cache / 'shell.zip.part'
        partial.write_bytes(b'ab')
        requests = []
        def opener(request, **kwargs):
            requests.append(request.get_header('Range'))
            self.assertEqual(partial.read_bytes(), b'ab')
            if len(requests) == 1:
                return Reply(b'', request.full_url)
            return Reply(b'cdef', request.full_url, 206, {'Content-Range': 'bytes 2-5/6'})

        with patch.object(self.cancel, 'wait', return_value=False):
            target = download(self.artifact, self.cache, self.cancel, opener=opener)
        self.assertEqual(requests, ['bytes=2-', 'bytes=2-'])
        self.assertEqual(target.read_bytes(), self.body)

    def test_complete_response_that_ignores_range_restarts_from_zero(self):
        partial = self.cache / 'shell.zip.part'
        partial.write_bytes(b'xx')
        def opener(request, **kwargs):
            self.assertEqual(request.get_header('Range'), 'bytes=2-')
            return Reply(self.body, request.full_url)

        target = download(self.artifact, self.cache, self.cancel, opener=opener)
        self.assertEqual(target.read_bytes(), self.body)
        self.assertFalse(partial.exists())

    def test_range_requests_share_tls_setup_and_check_bad_cache_once(self):
        step = installer.CHUNK
        body = b'a' * (2 * step + 1)
        artifact = Artifact('range.zip', self.url, hashlib.sha256(body).hexdigest(), len(body))
        target = self.cache / artifact.filename
        target.write_bytes(b'z' * len(body))
        ranges = []
        def opener(request, **kwargs):
            start = len(ranges) * step
            end = min(start + step, len(body)) - 1
            ranges.append(request.get_header('Range'))
            self.assertEqual(ranges[-1], f'bytes={start}-{end}')
            return Reply(body[start:end+1], request.full_url, 206,
                         {'Content-Range': f'bytes {start}-{end}/{len(body)}'})

        with (patch.object(installer, 'digest', wraps=installer.digest) as verify,
              patch.object(ssl, 'create_default_context', wraps=ssl.create_default_context) as tls):
            checks = []
            result = download(artifact, self.cache, self.cancel, opener=opener, range_bytes=step,
                              before_transfer=checks.append)
            self.assertEqual(checks, [len(body)])
            self.assertEqual(result.read_bytes(), body)
            self.assertEqual(len(ranges), 3)
            self.assertEqual([call.args[0] for call in verify.call_args_list],
                             [target, self.cache / 'range.zip.part'])
            tls.assert_called_once()
            tls.reset_mock()
            self.assertEqual(download(artifact, self.cache, self.cancel, opener=opener), target)
            tls.assert_not_called()
            self.assertEqual(len(ranges), 3)

    def test_cache_hit_needs_one_hash_and_no_write_preflight(self):
        target = self.cache / self.artifact.filename
        target.write_bytes(self.body)
        with patch.object(installer, 'digest', wraps=installer.digest) as verify:
            result = download(self.artifact, self.cache, self.cancel, opener=self.fail, before_transfer=self.fail)
        self.assertEqual(result, target)
        verify.assert_called_once_with(target, self.cancel)

    def test_invalid_cached_file_is_checked_before_any_transfer(self):
        target = self.cache / self.artifact.filename
        target.write_bytes(b'x' * self.artifact.size)
        checked = []
        def no_space(remaining):
            checked.append(remaining)
            raise OSError('insufficient space')
        with self.assertRaisesRegex(OSError, 'insufficient space'):
            download(self.artifact, self.cache, self.cancel, opener=self.fail, before_transfer=no_space)
        self.assertEqual(checked, [self.artifact.size])
        self.assertFalse(target.with_name(target.name + '.part').exists())

    def test_cached_links_are_refused_even_when_the_bytes_match(self):
        other = self.cache / 'fixture'
        other.write_bytes(self.body)
        target = self.cache / self.artifact.filename
        target.symlink_to(other)
        with self.assertRaises(ValueError):
            download(self.artifact, self.cache, self.cancel, opener=self.fail)
        self.assertEqual(other.read_bytes(), self.body)

    def test_mirror_content_still_must_match_pinned_digest(self):
        def opener(request, **kwargs): return Reply(b'123456', request.full_url)
        with self.assertRaisesRegex(ValueError, 'SHA256'):
            download(self.artifact, self.cache, self.cancel, opener=opener)
        self.assertFalse((self.cache / 'shell.zip').exists())
        self.assertFalse((self.cache / 'shell.zip.part').exists())

    def test_complete_partial_resumes_offline_after_verified_download_was_interrupted(self):
        partial = self.cache / 'shell.zip.part'
        partial.write_bytes(self.body)
        def offline(*args, **kwargs):
            self.fail('A complete matching partial must not require the network')
        with patch.object(ssl, 'create_default_context') as tls:
            target = download(self.artifact, self.cache, self.cancel, opener=offline)
            tls.assert_not_called()
        self.assertEqual(target.read_bytes(), self.body)
        self.assertFalse(partial.exists())

    def test_cancel_after_verification_keeps_the_complete_partial_for_retry(self):
        partial = self.cache / 'shell.zip.part'
        partial.write_bytes(self.body)
        digest = installer.digest
        def cancel_after_read(path, cancel):
            value = digest(path, cancel)
            cancel.set()
            return value
        with (patch.object(installer, 'digest', side_effect=cancel_after_read),
              self.assertRaises(installer.InstallationCancelled)):
            download(self.artifact, self.cache, self.cancel, opener=self.fail)
        self.assertFalse((self.cache / self.artifact.filename).exists())
        self.assertEqual(partial.read_bytes(), self.body)
        self.cancel.clear()
        result = download(self.artifact, self.cache, self.cancel, opener=self.fail)
        self.assertEqual(result.read_bytes(), self.body)

    def test_wrong_full_size_partial_is_replaced_only_after_a_verified_download(self):
        partial = self.cache / 'shell.zip.part'
        partial.write_bytes(b'broken')
        requests = []
        def opener(request, **kwargs):
            requests.append(request.get_header('Range'))
            return Reply(self.body, request.full_url)
        target = download(self.artifact, self.cache, self.cancel, opener=opener)
        self.assertEqual(requests, [None])
        self.assertEqual(target.read_bytes(), self.body)
        self.assertFalse(partial.exists())

    def test_certificate_failure_is_not_bypassed_by_fallback(self):
        calls = []
        def opener(request, **kwargs):
            calls.append(request.full_url)
            raise ssl.SSLCertVerificationError('untrusted test certificate')
        with self.assertRaises(ssl.SSLCertVerificationError):
            download(self.artifact, self.cache, self.cancel, opener=opener)
        self.assertEqual(len(calls), 1)


if __name__ == '__main__': unittest.main()
