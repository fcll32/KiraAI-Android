"""Bounded growth for host logs, downloads and caches (plan R5C3).

Rules confirmed by the user on 2026-11-15:
- a component log over 8 MiB is rotated and two older logs are kept;
- retain the pinned SnowLuma and QQ packages and their resumable downloads;
- two old panel backups are kept;
- APT, pip and npm caches are cleared only when free space is under 1 GiB.
(The downloaded APK update is handled by the Android app, which can tell whether it was installed.)

Never touched: KiraAI or QQ data, plugins, Kira backups (their own two-copy rule applies),
and anything whose name or type this module does not recognise.

`apply` runs only while no guest process exists, so nothing it removes can be in use.
"""
import os
from pathlib import Path
import re
import shutil
import stat
import tempfile
import time

from runtime_records import write_json
from linux_installer import checkpoint
from runtime_paths import RuntimePaths

LOG_LIMIT = 8 * 1024 * 1024
LOG_KEEP = 2
PANEL_BACKUP_KEEP = 2
PACKAGE_CACHE_FREE = 1024 * 1024 * 1024
# The guest /tmp survives restarts, unlike a booted Linux; entries untouched this long go.
GUEST_TMP_MAX_AGE = 7 * 24 * 3600
_TMP_SCAN_LIMIT = 20000
REPORT = 'retention-report.json'

_HEX32 = re.compile(r'[0-9a-f]{32}')
_LOG = re.compile(r'[A-Za-z0-9_.-]+\.log')
_DOWNLOAD = (re.compile(r'SnowLuma-v\d+\.\d+\.\d+-linux-(?:arm64|x64)-lite\.tar\.gz'),
             re.compile(r'linuxqq_\d+\.\d+\.\d+-\d+_(?:arm64|amd64)\.deb'))
# Package-manager caches inside the guest: (guest-relative directory, what it is).
_PACKAGE_CACHES = (('var/cache/apt/archives', 'apt'), ('root/.cache/pip', 'pip'), ('root/.npm/_cacache', 'npm'))


def _owned_dir(path):
    return not Path(path).is_symlink() and Path(path).is_dir()


def _bytes(path):
    path = Path(path)
    if path.is_symlink():
        return 0
    if path.is_file():
        return path.stat().st_size
    total = 0
    for folder, names, files in os.walk(path):
        names[:] = [name for name in names if not (Path(folder) / name).is_symlink()]
        for name in files:
            try:
                total += (Path(folder) / name).lstat().st_size
            except OSError:
                pass
    return total


def _delete(path):
    path = Path(path)
    if path.is_symlink() or path.is_file():
        path.unlink()
        return
    for folder, names, _ in os.walk(path):
        for name in names:
            child = Path(folder) / name
            if not child.is_symlink():
                os.chmod(child, 0o700)
    shutil.rmtree(path)


def _age_log_copies(path):
    dropped = 0
    oldest = path.with_name(path.name + '.' + str(LOG_KEEP))
    if oldest.is_file() and not oldest.is_symlink():
        dropped = oldest.stat().st_size
        oldest.unlink()
    for index in range(LOG_KEEP - 1, 0, -1):
        older = path.with_name(path.name + '.' + str(index))
        if older.is_file() and not older.is_symlink():
            os.replace(older, path.with_name(path.name + '.' + str(index + 1)))
    return dropped


def rotate_log(path):
    """Before a writer opens it: shift name.log -> name.log.1 -> name.log.2, dropping the oldest. Returns bytes dropped."""
    path = Path(path)
    if path.is_symlink() or not path.is_file() or path.stat().st_size <= LOG_LIMIT:
        return 0
    dropped = _age_log_copies(path)
    os.replace(path, path.with_name(path.name + '.1'))
    return dropped


def truncate_log(path, cancel=None):
    """Archive a stable snapshot, then truncate the same append-only inode."""
    path = Path(path)
    if path.is_symlink() or not path.is_file():
        return 0
    temporary = None
    try:
        with path.open('r+b', buffering=0) as source:
            info = os.fstat(source.fileno())
            if not stat.S_ISREG(info.st_mode) or info.st_size <= LOG_LIMIT:
                return 0
            with tempfile.NamedTemporaryFile(prefix='.' + path.name + '-', suffix='.tmp',
                                             dir=path.parent, delete=False) as target:
                temporary = Path(target.name)
                remaining = info.st_size
                while remaining:
                    if cancel is not None:
                        checkpoint(cancel)
                    data = source.read(min(remaining, 1024 * 1024))
                    if not data:
                        return 0
                    target.write(data)
                    remaining -= len(data)
            if os.fstat(source.fileno()).st_size != info.st_size:
                # A producer appended during the copy. Preserve the complete
                # live log and let the next maintenance pass try again.
                return 0
            if cancel is not None:
                checkpoint(cancel)
            dropped = _age_log_copies(path)
            os.replace(temporary, path.with_name(path.name + '.1'))
            temporary = None
            if os.fstat(source.fileno()).st_size == info.st_size:
                source.truncate(0)
            return dropped
    finally:
        if temporary is not None:
            temporary.unlink(missing_ok=True)


def _record(report, kind, removed=None, size=0, keep=None, reason=None):
    if removed is not None:
        report['removed'].append({'kind': kind, 'name': removed, 'bytes': size})
        report['reclaimed_bytes'][kind] = report['reclaimed_bytes'].get(kind, 0) + size
    if keep is not None:
        report['kept_for_review'].append({'kind': kind, 'name': keep, 'reason': reason})


def _logs(state, report):
    for path in sorted(state.iterdir()):
        if _LOG.fullmatch(path.name) and not path.is_symlink() and path.is_file():
            dropped = rotate_log(path)
            if dropped:
                _record(report, 'logs', path.name + '.' + str(LOG_KEEP), dropped)


def _downloads(state, current, report, cancel):
    bridge = state / 'snowluma'
    directory = bridge / 'downloads'
    if not current or not _owned_dir(bridge) or not _owned_dir(directory):
        return
    for path in directory.iterdir():
        checkpoint(cancel)
        name = path.name.removesuffix('.part')
        if name in current:
            continue
        if path.is_symlink() or not path.is_file() or not any(rule.fullmatch(name) for rule in _DOWNLOAD):
            _record(report, 'snowluma_downloads', keep=path.name, reason='unrecognised')
            continue
        size = path.stat().st_size
        path.unlink()
        _record(report, 'snowluma_downloads', removed=path.name, size=size)


def _panel_backups(state, report):
    directory = state / 'panel-backups'
    if not _owned_dir(directory):
        return
    backups = []
    for path in directory.iterdir():
        if not _HEX32.fullmatch(path.name) or not _owned_dir(path):
            _record(report, 'panel_backups', keep=path.name, reason='unrecognised')
            continue
        backups.append((path.stat().st_mtime, path.name, path))
    backups.sort(reverse=True)
    for _, name, path in backups[PANEL_BACKUP_KEEP:]:
        size = _bytes(path)
        _delete(path)
        _record(report, 'panel_backups', removed=name, size=size)


def _package_caches(root, report, cancel):
    usage = shutil.disk_usage(root)
    report['free_bytes_before'] = usage.free
    if usage.free >= PACKAGE_CACHE_FREE:
        return
    report['package_caches_cleaned'] = True
    for relative, kind in _PACKAGE_CACHES:
        directory = Path(root) / relative
        if not _owned_dir(directory):
            continue
        for path in directory.iterdir():
            checkpoint(cancel)
            if path.is_symlink():
                continue
            if kind == 'apt' and path.name in ('lock',):
                continue
            if kind == 'apt' and path.name == 'partial' and path.is_dir():
                for item in path.iterdir():
                    if item.is_file() and not item.is_symlink():
                        size = item.stat().st_size
                        item.unlink()
                        _record(report, 'package_caches', removed='apt/partial/' + item.name, size=size)
                continue
            if kind == 'apt' and not (path.is_file() and path.name.endswith('.deb')):
                continue
            size = _bytes(path)
            _delete(path)
            _record(report, 'package_caches', removed=kind + '/' + path.name, size=size)


def _newest_change(path):
    """Latest mtime anywhere in the entry, or None when it is too large to scan (then it is kept)."""
    newest = path.lstat().st_mtime
    if not stat.S_ISDIR(path.lstat().st_mode):
        return newest
    seen = 0
    for folder, names, files in os.walk(path):
        for name in names + files:
            seen += 1
            if seen > _TMP_SCAN_LIMIT:
                return None
            try:
                newest = max(newest, (Path(folder) / name).lstat().st_mtime)
            except OSError:
                pass
    return newest


def _guest_tmp(root, report, cancel, now=None):
    """Remove guest /tmp entries nothing has changed for a week (browser profiles left by a kill, old locks).

    Runs before any guest process exists, so nothing here is open. A cache that is
    still rewritten keeps a recent time and stays.
    """
    directory = Path(root) / 'tmp'
    if not _owned_dir(directory):
        return
    now = time.time() if now is None else now
    for path in sorted(directory.iterdir()):
        checkpoint(cancel)
        try:
            newest = _newest_change(path)
            if newest is None or now - newest < GUEST_TMP_MAX_AGE:
                continue
            size = _bytes(path)
            if stat.S_ISDIR(path.lstat().st_mode):
                _delete(path)
            else:
                # Files, links, sockets and FIFOs alike; a link is removed, never followed.
                path.unlink()
            _record(report, 'guest_tmp', removed=path.name, size=size)
        except OSError:
            _record(report, 'guest_tmp', keep=path.name, reason='not removable')


def apply(home, root, cancel, *, current=()):
    """Apply each rule independently before starting any guest process."""
    paths = RuntimePaths(home, root)
    state = paths.state
    report = {'version': 1, 'at_unix_ms': int(time.time() * 1000), 'reclaimed_bytes': {}, 'removed': [],
              'kept_for_review': [], 'errors': [], 'package_caches_cleaned': False}
    steps = (('logs', lambda: _logs(state, report)),
             ('snowluma_downloads', lambda: _downloads(state, current, report, cancel)),
             ('panel_backups', lambda: _panel_backups(state, report)),
             ('package_caches', lambda: _package_caches(root, report, cancel)),
             ('guest_tmp', lambda: _guest_tmp(root, report, cancel)))
    for kind, step in steps:
        checkpoint(cancel)
        try:
            step()
        except (OSError, ValueError) as error:
            report['errors'].append({'kind': kind, 'error': type(error).__name__})
    report['reclaimed_total_bytes'] = sum(report['reclaimed_bytes'].values())
    write_json(state / REPORT, report)
    return report
