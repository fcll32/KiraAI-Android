"""Measure private data and check additional disk space before owned writes."""
from dataclasses import dataclass
import os
from pathlib import Path
import shutil
import stat
import tarfile

from runtime_records import write_json
from linux_installer import MAX_ROOTFS_BYTES, MAX_ROOTFS_FILES, checkpoint, member_path


BLOCK_ESTIMATE = 4096
SAFETY_MARGIN = 32 * 1024 * 1024
REPORT = 'space-preflight.json'


class SpaceUnavailable(RuntimeError):
    pass


@dataclass(frozen=True)
class Allocation:
    role: str
    destination: Path
    bytes: int


def estimated_bytes(size):
    """Round file content to 4 KiB and allow a block per entry for metadata."""
    return ((size + BLOCK_ESTIMATE - 1) // BLOCK_ESTIMATE + 1) * BLOCK_ESTIMATE


def _directory(path):
    path = Path(path).absolute()
    while True:
        try:
            if not stat.S_ISDIR(path.lstat().st_mode):
                raise OSError('Storage destination is not a private directory')
            return path
        except FileNotFoundError:
            if path == path.parent:
                raise
            path = path.parent


def require_space(action, allocations, cancel, report_path=None, *, alternative_phases=()):
    """Check the concurrent extra bytes on each distinct destination volume."""
    volumes = {}
    for phase in (allocations, *alternative_phases):
        for identity, use in _volume_totals(phase, cancel).items():
            previous = volumes.setdefault(identity, use)
            if use['extra_bytes'] > previous['extra_bytes']:
                previous['roles'] = use['roles']
                previous['extra_bytes'] = use['extra_bytes']
            free, other = previous['available_bytes'], use['available_bytes']
            previous['available_bytes'] = None if free is None or other is None else min(free, other)
    decision = 'sufficient'
    for volume in volumes.values():
        volume['reserve_bytes'] = SAFETY_MARGIN
        volume['required_bytes'] = volume['extra_bytes'] + SAFETY_MARGIN
        available = volume['available_bytes']
        if available is None:
            volume['decision'] = 'unknown'
            decision = 'unknown'
        elif available < volume['required_bytes']:
            volume['decision'] = 'insufficient'
            if decision != 'unknown':
                decision = 'insufficient'
        else:
            volume['decision'] = 'sufficient'
    result = {'version': 1, 'action': action, 'decision': decision, 'volumes': list(volumes.values())}
    checkpoint(cancel)
    if report_path is not None:
        _write_report(Path(report_path), result)
    if decision == 'unknown':
        raise SpaceUnavailable('无法确认本次操作所需的可用空间')
    if decision == 'insufficient':
        raise SpaceUnavailable('可用存储不足，请在设备状态查看预计所需空间')
    return result


def _volume_totals(allocations, cancel):
    volumes = {}
    for allocation in allocations:
        checkpoint(cancel)
        if type(allocation.bytes) is not int or allocation.bytes < 0:
            raise ValueError('Invalid additional storage requirement')
        if allocation.bytes == 0:
            continue
        try:
            directory = _directory(allocation.destination)
            identity = ('volume', directory.stat().st_dev)
        except OSError:
            directory = None
            identity = ('unknown', allocation.destination)
        try:
            available = shutil.disk_usage(directory).free if directory is not None else None
        except OSError:
            available = None
        volume = volumes.setdefault(identity, {'roles': [], 'extra_bytes': 0, 'available_bytes': available})
        volume['roles'].append(allocation.role)
        volume['extra_bytes'] += allocation.bytes
        previous = volume['available_bytes']
        volume['available_bytes'] = None if previous is None or available is None else min(previous, available)
    return volumes


def _write_report(path, report):
    try:
        write_json(path, report)
    except OSError:
        # A full disk can also refuse the diagnostic. Preserve the original decision.
        pass


def download_check(action, cache, cancel, report):
    """Called by the downloader once it knows how many uncached bytes remain."""
    def check(remaining):
        require_space(action, [Allocation('download', cache, remaining)], cancel, report)
    return check


def tree_size(path, cancel, *, skip_top_level=()):
    """Return logical, allocated and copy estimates without following links."""
    path = Path(path)
    logical = copy = count = 0
    allocated = 0
    stack = [path]
    seen = set()
    while stack:
        checkpoint(cancel)
        current = stack.pop()
        try:
            info = current.lstat()
        except FileNotFoundError:
            if current == path:
                continue
            raise
        count += 1
        if count > MAX_ROOTFS_FILES:
            raise SpaceUnavailable('文件数量超过空间预检上限')
        identity = info.st_dev, info.st_ino
        if identity not in seen:
            seen.add(identity)
            blocks = getattr(info, 'st_blocks', None)
            allocated = None if allocated is None or blocks is None else allocated + blocks * 512
        regular = stat.S_ISREG(info.st_mode)
        logical += info.st_size if regular else 0
        copy += estimated_bytes(info.st_size if regular else 0)
        if stat.S_ISDIR(info.st_mode):
            with os.scandir(current) as children:
                for child in children:
                    checkpoint(cancel)
                    if current != path or child.name not in skip_top_level:
                        stack.append(Path(child.path))
                    if len(stack) + count > MAX_ROOTFS_FILES:
                        raise SpaceUnavailable('文件数量超过空间预检上限')
    return {'logical_bytes': logical, 'allocated_bytes': allocated, 'copy_bytes': copy}


def tar_bytes(path, cancel, *, strip_components=0):
    total = logical = 0
    sizes, hardlinks = {}, []
    with tarfile.open(path, 'r:*') as archive:
        for count, member in enumerate(archive, start=1):
            checkpoint(cancel)
            size = member.size if member.isfile() else 0
            logical += size
            total += estimated_bytes(size)
            if count > MAX_ROOTFS_FILES or logical > MAX_ROOTFS_BYTES:
                raise ValueError('Runtime archive exceeds installation limits')
            if member.isfile() or member.islnk():
                name = member_path(member.name, strip_components)
                if name is None:
                    continue
                key = name.as_posix()
                if member.islnk():
                    source = member_path(member.linkname, strip_components)
                    if source is None:
                        raise ValueError('Invalid runtime hardlink')
                    hardlinks.append((key, source.as_posix()))
                else:
                    sizes[key] = size
    # The extractor installs deferred links in archive order. On a filesystem
    # without hard links, each copy can itself be the source of the next copy.
    for name, source in hardlinks:
        checkpoint(cancel)
        size = sizes.get(source, 0)
        total += estimated_bytes(size)
        sizes[name] = size
    return total


def zip_bytes(archive, cancel):
    total = logical = 0
    for count, member in enumerate(archive.infolist(), start=1):
        checkpoint(cancel)
        logical += member.file_size
        total += estimated_bytes(member.file_size)
        if count > MAX_ROOTFS_FILES or logical > MAX_ROOTFS_BYTES:
            raise ValueError('Runtime archive exceeds installation limits')
    return total
