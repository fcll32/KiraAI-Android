"""Optional Debian packages for plugin features the core runtime does not need.

They are installed after the core bootstrap and never block KiraAI from
starting: a failed or offline attempt is logged and retried on a later start.
The host's own groups and the user's list are installed and retried separately.

* ``fonts``: one CJK font, so Pillow and browser-rendered images can show Chinese.
* ``browser``: the shared libraries Playwright's own Debian 12 list names for
  Chromium (identical names on arm64), plus Latin and emoji fonts. Selected only
  when an installed plugin uses a browser automation library.
* ``KIRA_HOST_APT_PACKAGES``: extra package names a user lists in the app's
  environment variables (for example ``ffmpeg``).
"""
import os
from pathlib import Path
import re
import shlex
from runtime_records import write_json
from runtime_paths import read_private_json

MARKER = '.kira-host-extra-packages.json'
FONT_PACKAGES = ('fonts-wqy-zenhei', 'fontconfig')
BROWSER_PACKAGES = (
    'libasound2', 'libatk-bridge2.0-0', 'libatk1.0-0', 'libatspi2.0-0', 'libcairo2', 'libcups2',
    'libdbus-1-3', 'libdrm2', 'libgbm1', 'libglib2.0-0', 'libnspr4', 'libnss3', 'libpango-1.0-0',
    'libx11-6', 'libxcb1', 'libxcomposite1', 'libxdamage1', 'libxext6', 'libxfixes3', 'libxkbcommon0',
    'libxrandr2', 'libfontconfig1', 'libfreetype6', 'fonts-liberation', 'fonts-noto-color-emoji')
USER_VARIABLE = 'KIRA_HOST_APT_PACKAGES'
MAX_USER_PACKAGES = 32
_PACKAGE = re.compile(r'[a-z0-9][a-z0-9+.-]{1,62}')
_BROWSER_REQUIREMENT = re.compile(
    r'^\s*(playwright|pyppeteer|selenium|nodriver|drissionpage|html2image|undetected[-_.]chromedriver)(?![a-z0-9_.-])',
    re.IGNORECASE | re.MULTILINE)
_BROWSER_IMPORT = re.compile(
    r'^\s*(?:from|import)\s+(playwright|pyppeteer|selenium|nodriver|DrissionPage|html2image|undetected_chromedriver)\b', re.MULTILINE)
_INCLUDE = re.compile(r'^[ \t]*(?:-r[ \t]*|--requirement(?:=|[ \t]+))(.+)$', re.MULTILINE)
_MAX_REQUIREMENTS_FILES = 32
_MAX_SOURCE_FILES = 400
_MAX_SOURCE_BYTES = 512 * 1024


class PackageListError(ValueError):
    """The user's package list is invalid; the message is safe to show."""


def user_packages(environment):
    raw = (environment or {}).get(USER_VARIABLE, '')
    names = [item for item in re.split(r'[\s,]+', raw.strip()) if item]
    if len(names) > MAX_USER_PACKAGES:
        raise PackageListError(USER_VARIABLE + ' 最多列出 32 个软件包')
    for name in names:
        if not _PACKAGE.fullmatch(name):
            raise PackageListError(USER_VARIABLE + ' 只能包含 Debian 软件包名，用空格或逗号分隔')
    return list(dict.fromkeys(names))


def _read(path, limit):
    try:
        if path.is_symlink() or not path.is_file() or path.stat().st_size > limit:
            return ''
        return path.read_text(encoding='utf-8-sig', errors='replace')
    except OSError:
        return ''


def _browser_requirement(plugin):
    """Follow local pip -r includes without reading outside the plugin or fetching URLs."""
    pending = [plugin / 'requirements.txt']
    seen = set()
    while pending:
        path = pending.pop()
        if path in seen or not path.is_relative_to(plugin):
            continue
        seen.add(path)
        if any(parent.is_symlink() for parent in path.parents if parent.is_relative_to(plugin)):
            continue
        text = _read(path, 65536)
        if _BROWSER_REQUIREMENT.search(text):
            return True
        for match in _INCLUDE.finditer(text):
            if len(seen) + len(pending) >= _MAX_REQUIREMENTS_FILES:
                break
            try:
                args = shlex.split(match[1], comments=True)
            except ValueError:
                continue
            if len(args) != 1 or ':' in args[0] or '\0' in args[0] or Path(args[0]).is_absolute():
                continue
            pending.append(Path(os.path.normpath(path.parent / args[0])))
    return False


def _uses_browser(plugin):
    if _browser_requirement(plugin):
        return True
    checked = 0
    stack = [plugin]
    while stack and checked < _MAX_SOURCE_FILES:
        folder = stack.pop()
        try:
            entries = sorted(folder.iterdir())
        except OSError:
            continue
        for entry in entries:
            if entry.is_symlink():
                continue
            if entry.is_dir():
                if entry.name not in ('node_modules', '.git', '__pycache__', 'venv', '.venv'):
                    stack.append(entry)
            elif entry.suffix == '.py':
                checked += 1
                if _BROWSER_IMPORT.search(_read(entry, _MAX_SOURCE_BYTES)):
                    return True
                if checked >= _MAX_SOURCE_FILES:
                    break
    return False


def browser_plugins(plugins_dir):
    plugins_dir = Path(plugins_dir)
    if not plugins_dir.is_dir() or plugins_dir.is_symlink():
        return []
    found = []
    for plugin in sorted(plugins_dir.iterdir()):
        if plugin.is_dir() and not plugin.is_symlink() and _uses_browser(plugin):
            found.append(plugin.name)
    return found


def builtin(plugins_dir, installed_packages=()):
    """Return (ordered package names, reasons) the host itself selects for this start.

    The user's list is a separate apt transaction, so a name Debian does not
    know can never hold these back.
    """
    packages = list(FONT_PACKAGES)
    reasons = ['fonts']
    if set(BROWSER_PACKAGES).issubset(installed_packages):
        return packages, reasons
    users = browser_plugins(plugins_dir)
    if users:
        packages += BROWSER_PACKAGES
        reasons.append('browser:' + ','.join(users[:8]))
    return list(dict.fromkeys(packages)), reasons


def installed(root):
    try:
        value = read_private_json(Path(root) / MARKER)
        packages = value.get('packages') if isinstance(value, dict) else None
        if not isinstance(packages, list) or not all(isinstance(name, str) for name in packages):
            return set()
        return set(packages)
    except (OSError, ValueError):
        return set()


def missing(root, packages):
    done = installed(root)
    return [name for name in packages if name not in done]


def record(root, packages):
    target = Path(root) / MARKER
    write_json(target, {'packages': sorted(installed(root) | set(packages))})
