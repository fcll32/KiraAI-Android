"""Make the official program directory's ``data`` name resolve to the bound user data.

Official KiraAI runs here with ``--data-dir /var/lib/kira`` and its working
directory at ``/opt/KiraAI``. Many community plugins still write to a relative
``data/...`` path, which an ordinary installation resolves to the data
directory. Without this link those files land inside the program tree instead.

The link is a guest-absolute symbolic link, so backups store it as a link and the
official source updater leaves it alone (it never replaces a top-level ``data``).
Files that earlier plugins already wrote under the program tree are merged into
the user data; anything that would overwrite user data is kept aside instead.
"""
import errno
import os
from pathlib import Path
import shutil
import time

# Top-level user-data names the official core owns. Stray copies never merge into them.
_PROTECTED = frozenset({'plugins', 'config', 'dist', 'skills', 'webui.json', 'updates',
                        '.jwt_secret', 'telemetry_config.json', 'plugin_src'})


def _protected(parts):
    return len(parts) == 1 and (parts[0] in _PROTECTED or parts[0].startswith('data.db'))


def _move(source, target):
    try:
        os.rename(source, target)
    except OSError as error:
        if error.errno != errno.EXDEV:
            raise
        shutil.move(str(source), str(target))


def _merge(source, target, parts=()):
    """Move entries that do not exist yet; return how many were moved. Links are moved, never followed."""
    moved = 0
    with os.scandir(source) as entries:
        children = sorted(entries, key=lambda entry: entry.name)
    for entry in children:
        name_parts = (*parts, entry.name)
        destination = Path(target) / entry.name
        if _protected(name_parts):
            continue
        if not os.path.lexists(destination):
            _move(entry.path, destination)
            moved += 1
        elif (entry.is_dir(follow_symlinks=False) and destination.is_dir()
              and not destination.is_symlink()):
            moved += _merge(entry.path, destination, name_parts)
    return moved


def _remove_empty_directories(top):
    # Bottom-up rmdir only succeeds on empty real directories; links and files stay.
    for folder, _, _ in os.walk(top, topdown=False):
        try:
            os.rmdir(folder)
        except OSError:
            pass


def _set_aside(program, link, now):
    stamp = time.strftime('%Y%m%d-%H%M%S', time.localtime(now()))
    leftover = program / ('data.misplaced-' + stamp)
    index = 1
    while os.path.lexists(leftover):
        index += 1
        leftover = program / f'data.misplaced-{stamp}-{index}'
    _move(link, leftover)
    return leftover.name


def link_program_data(program, data, guest_data, *, now=time.time):
    """Ensure ``program/data`` is a link to ``guest_data``; return a small report for the log."""
    program, data = Path(program), Path(data)
    if not program.is_dir() or program.is_symlink():
        return {'state': 'skipped', 'reason': 'program directory missing'}
    data.mkdir(parents=True, exist_ok=True)
    link = program / 'data'
    report = {'state': 'linked', 'moved': 0, 'leftover': None}
    if link.is_symlink():
        if os.readlink(link) == guest_data:
            return {'state': 'unchanged'}
        link.unlink()
    elif link.is_dir():
        report['moved'] = _merge(link, data)
        _remove_empty_directories(link)
        if os.path.lexists(link):
            report['leftover'] = _set_aside(program, link, now)
    elif os.path.lexists(link):
        report['leftover'] = _set_aside(program, link, now)
    os.symlink(guest_data, link)
    return report
