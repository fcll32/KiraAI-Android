"""Install and supervise the pinned SnowLuma distribution and its QQ login display."""
from contextlib import suppress
from http.client import HTTPException
import os
from pathlib import Path
import platform
import secrets
import shutil
import tempfile
import time
import uuid

from runtime_records import write_json
from initial_tokens import remember_initial_token
from linux_installer import Artifact, checkpoint, download, unpack_rootfs
from panel_health import request
from runtime_paths import SNOWLUMA_PROGRAM, RuntimePaths, private_path, read_private_file, read_private_json, root_path
from storage_space import Allocation, REPORT, download_check, require_space, tar_bytes

VERSION = 'v2.4.3'
QQ_VERSION = '3.2.36-55123'
PANEL_PORT, SCREEN_PORT, VNC_PORT = 6099, 6100, 5911
PROGRAM = SNOWLUMA_PROGRAM
QQ = '/opt/QQ/qq'
NODE = '/opt/kira-node/bin/node'
STATE_GUEST = '/run/kira-host/snowluma'
INSTALL_MARKER = '.kira-snowluma.json'
# Sizes and SHA-256 from the v2.4.3 release and the reviewed Linux QQ packages.
_RELEASE = 'https://github.com/xxynet/SnowLuma/releases/download/' + VERSION + '/'
_ARTIFACTS = {
    'arm64': (8065939, 'b78bdf3928f122c04a6be82d2a256a427fc6ef41d02a1d3fe212381f228fdeba',
              210107460, '9cb27974987d012d4997f7f86c5dabae0e8393f309c3171913a4eb815f771b25'),
    'amd64': (8124544, 'f1f54a1b67093464a18525e34fde71dd19f54c32c136cab52cfcce2f0b903271',
              189042132, '92336673431dee3a06f5bb5143bac0127617515c10383e712791106ad3314a9f'),
}
_PACKAGES = ('xvfb', 'xauth', 'x11-utils', 'x11vnc', 'novnc', 'websockify',
             'libgbm1', 'libasound2', 'libgssapi-krb5-2', 'libgcrypt20')
_VIEWER = '/usr/share/novnc/vnc.html'


class SetupError(RuntimeError):
    pass


def _atomic(path, value):
    path = Path(path)
    path.parent.mkdir(parents=True, exist_ok=True)
    write_json(path, value, durable=True)


def _arch():
    value = platform.machine().lower()
    architecture = {'aarch64': 'arm64', 'arm64': 'arm64',
                    'x86_64': 'amd64', 'amd64': 'amd64'}.get(value)
    if architecture is None:
        raise ValueError('SnowLuma 仅支持 ARM64 和 x86_64')
    return architecture


def _get(artifact, cache, cancel, publish, before_transfer=None):
    stage = 'snowluma_download'
    first_done = first_time = last_publish = None
    last_done = None
    last_total = artifact.size
    speed = None

    def progress(done, total):
        nonlocal first_done, first_time, last_publish, last_done, last_total, speed
        now = time.monotonic()
        restarted = last_done is not None and done < last_done
        if first_done is None or restarted:
            first_done, first_time = done, now
        last_done, last_total = done, total
        speed = max(0.0, (done - first_done) / max(0.001, now - first_time))
        verifying = bool(total and done == total)
        if last_publish is not None and now - last_publish < 0.5 and not (restarted or verifying):
            return
        last_publish = now
        percent = min(100.0, done * 100.0 / total) if total else None
        detail = '正在校验 ' if verifying else '正在下载 '
        publish(stage, detail + artifact.filename, None,
                transfer_active=True, transfer_kind='download',
                transfer_label=artifact.filename, transfer_done_bytes=done,
                transfer_total_bytes=total, transfer_percent=percent,
                transfer_bytes_per_second=speed, transfer_complete=False)

    publish(stage, '正在下载或校验 ' + artifact.filename, None,
            transfer_active=True, transfer_kind='download', transfer_label=artifact.filename,
            transfer_done_bytes=None, transfer_total_bytes=artifact.size, transfer_percent=None,
            transfer_bytes_per_second=None, transfer_complete=False)
    complete = False
    try:
        path = download(artifact, cache, cancel, progress, range_bytes=1024 * 1024,
                        before_transfer=before_transfer)
        complete = True
        last_done, last_total = artifact.size, artifact.size
        return path
    finally:
        publish(stage, '已校验 ' + artifact.filename if complete else '传输已停止：' + artifact.filename,
                None, transfer_active=False, transfer_kind='download', transfer_label=artifact.filename,
                transfer_done_bytes=last_done, transfer_total_bytes=last_total,
                transfer_percent=(min(100.0, last_done * 100.0 / last_total)
                                  if last_done is not None and last_total else None),
                transfer_bytes_per_second=speed, transfer_complete=complete)


def _artifacts(arch):
    sl_size, sl_sha, qq_size, qq_sha = _ARTIFACTS[arch]
    release_arch = 'x64' if arch == 'amd64' else arch
    sl = f'SnowLuma-{VERSION}-linux-{release_arch}-lite.tar.gz'
    qq = f'linuxqq_{QQ_VERSION}_{arch}.deb'
    base = 'https://qqdl.gtimg.cn/qqfile/QQNT/9.9.38/beta/c5991759/'
    return Artifact(sl, _RELEASE + sl, sl_sha, sl_size), Artifact(qq, base + qq, qq_sha, qq_size)


def cache_names():
    return tuple(item.filename for item in _artifacts(_arch()))


def _state(home):
    path = private_path(RuntimePaths(home).state, 'snowluma')
    if path.is_symlink():
        raise SetupError('SnowLuma 数据目录不能是符号链接')
    return path


def _owned(program):
    if program.is_symlink() or not program.is_dir():
        return False
    try:
        return read_private_json(program / INSTALL_MARKER, 1024) == {'version': VERSION, 'qq_version': QQ_VERSION}
    except (OSError, ValueError):
        return False


def _present(path):
    return not path.is_symlink() and path.is_file() and path.stat().st_size > 0


def _bindings_ready(program):
    for name in ('config', 'logs'):
        path = program / name
        if not path.is_symlink() or os.readlink(path) != STATE_GUEST + '/' + name:
            return False
    return True


def _program_ready(program):
    arch = _arch()
    native = 'x64' if arch == 'amd64' else arch
    required = ('index.mjs', 'check-node-version.cjs', 'client/index.html',
                f'native/snowluma-linux-{native}.node', f'native/snowluma-linux-{native}.so',
                f'native/websocket-linux-{native}.node')
    return all(_present(private_path(program, path)) for path in required)


def metadata(root):
    # A damaged optional bridge must never prevent KiraAI from starting.
    try:
        program = root_path(root, PROGRAM)
        # A crash between the two renames leaves a usable copy. Readers must never move it.
        if not os.path.lexists(program):
            program = program.with_name('SnowLuma.previous')
        installed = (_owned(program) and _bindings_ready(program) and _program_ready(program)
                     and _present(root_path(root, QQ)) and _present(root_path(root, _VIEWER)))
    except (OSError, ValueError, RuntimeError):
        installed = False
    return {'installed': installed, 'version': VERSION if installed else None,
            'qq_version': QQ_VERSION if installed else None}


def _check_program(program):
    if os.path.lexists(program) and not _owned(program):
        raise SetupError('SnowLuma 安装标记无效，已保留现有目录，请检查环境日志')
    for name in ('config', 'logs'):
        child = program / name
        if os.path.lexists(child) and (not child.is_symlink() or os.readlink(child) != STATE_GUEST + '/' + name):
            raise SetupError('SnowLuma 目录包含未托管的配置或日志，已保留原文件')


def resume_program(root):
    """Only the serial worker may finish an interrupted directory switch."""
    program = root_path(root, PROGRAM)
    previous = program.with_name('SnowLuma.previous')
    if not os.path.lexists(program) and os.path.lexists(previous):
        _check_program(previous)
        os.replace(previous, program)
    return program


def _retire(program, log):
    # An interrupted recursive delete must not leave a half-owned .previous blocking repair.
    retired = program.with_name('SnowLuma.removed-' + uuid.uuid4().hex)
    os.replace(program, retired)
    try:
        shutil.rmtree(retired)
    except OSError:
        with suppress(OSError):
            log.write(('SnowLuma cleanup pending: ' + retired.name + '\n').encode())


def ensure(root, home, command, log, cancel, publish, *, updating=False):
    node = Path(root) / NODE.lstrip('/')
    if not node.is_file():
        raise SetupError('SnowLuma 需要宿主内置的 Node.js，请先修复 Linux 环境')
    checkpoint(cancel)
    program = resume_program(root)
    previous = program.with_name('SnowLuma.previous')
    _check_program(program)
    if os.path.lexists(previous):
        _check_program(previous)
        if _bindings_ready(program) and _program_ready(program):
            _retire(previous, log)
        elif _bindings_ready(previous) and _program_ready(previous):
            _retire(program, log)
            os.replace(previous, program)
        else:
            raise SetupError('检测到未完成的 SnowLuma 程序替换，请检查环境日志')
    before = metadata(root)
    if before['installed'] and not updating:
        return before

    arch = _arch()
    release, qq = _artifacts(arch)
    paths = RuntimePaths(home, root)
    state = _state(home)
    cache = private_path(state, 'downloads')
    if cache.is_symlink():
        raise SetupError('SnowLuma 缓存目录不能是符号链接')
    report = paths.state / REPORT
    check = download_check('snowluma-download', cache, cancel, report)
    archive = _get(release, cache, cancel, publish, check)
    deb = _get(qq, cache, cancel, publish, check)
    amount = tar_bytes(archive, cancel)
    # Account for QQ's installed size, APT's downloads and the installed X11 stack.
    require_space('snowluma-install', [Allocation('programs', program.parent, amount + 1536 * 1024 * 1024)],
                  cancel, report)
    stage = program.with_name('SnowLuma.stage-' + uuid.uuid4().hex)
    try:
        publish('snowluma_unpack', '正在解包并核对 SnowLuma')
        unpack_rootfs(archive, stage, cancel)
        if not _program_ready(stage):
            raise SetupError('SnowLuma 安装包缺少运行文件')
        for name in ('config', 'logs'):
            _state_directory(state, name)
            (stage / name).symlink_to(STATE_GUEST + '/' + name, target_is_directory=True)
        publish('snowluma_packages', '正在安装 Linux QQ 和 QQ 画面依赖')
        command(['/usr/bin/dpkg', '--configure', '-a'], log)
        command(['/usr/bin/apt-get', '-o', 'APT::Status-Fd=3', 'update'], log)
        install = ['/usr/bin/apt-get', '-o', 'APT::Status-Fd=3', 'install', '-y', '--no-install-recommends']
        guest_deb = paths.as_guest_state(deb)
        command([*install, *_PACKAGES, guest_deb], log)
        # APT can report an already installed package when its files are missing.
        if not _present(root_path(root, QQ)):
            command([*install, '--reinstall', guest_deb], log)
        if not _present(root_path(root, _VIEWER)):
            command([*install, '--reinstall', 'novnc'], log)
        command([NODE, '/' + (stage / 'check-node-version.cjs').relative_to(root).as_posix()], log)
        if not _present(root_path(root, QQ)) or not _present(root_path(root, _VIEWER)):
            raise SetupError('Linux QQ 或 QQ 画面组件安装不完整')
        _atomic(stage / INSTALL_MARKER, {'version': VERSION, 'qq_version': QQ_VERSION})
        checkpoint(cancel)
        # Versioned content has one owner (the setup worker). A failed repair
        # retains the installed program and never removes its private state.
        if program.exists():
            os.replace(program, previous)
        try:
            os.replace(stage, program)
        except OSError:
            if previous.exists():
                os.replace(previous, program)
            raise
        if previous.exists():
            # The new program is already installed. A rename failure is retried on the next repair.
            try:
                _retire(previous, log)
            except OSError:
                with suppress(OSError):
                    log.write(b'SnowLuma previous copy cleanup pending\n')
    finally:
        if stage.exists():
            with suppress(OSError):
                shutil.rmtree(stage)
    return metadata(root)


def _secret(path, length):
    try:
        value = read_private_file(path, 64).decode('ascii').strip()
    except FileNotFoundError:
        value = secrets.token_hex(length // 2)
        temporary = None
        try:
            with tempfile.NamedTemporaryFile(mode='w', encoding='ascii', prefix='.credential-',
                                             dir=path.parent, delete=False) as stream:
                temporary = Path(stream.name)
                stream.write(value + '\n')
                stream.flush()
                os.fsync(stream.fileno())
            os.replace(temporary, path)
        finally:
            if temporary is not None:
                temporary.unlink(missing_ok=True)
    if len(value) != length or any(character not in '0123456789abcdef' for character in value):
        raise SetupError('SnowLuma 本机凭据文件无效')
    return value


def _state_directory(state, name):
    directory = private_path(state, name)
    if directory.is_symlink():
        raise SetupError('SnowLuma 私有数据目录不能是符号链接')
    directory.mkdir(parents=True, exist_ok=True, mode=0o700)


def prepare_launch(home):
    state = _state(home)
    for name in ('qq-home', 'display', 'config', 'logs'):
        _state_directory(state, name)
    for component, name, length in (('snowluma', 'bootstrap-password', 32), ('qq-screen', 'screen-password', 8)):
        value = _secret(private_path(state, name), length)
        remember_initial_token(home, component, value)


def ready(deadline):
    try:
        status, panel = request(PANEL_PORT, '/', deadline=deadline, max_bytes=8192, prefix=True)
        if status != 200 or b'<title>SnowLuma' not in panel:
            return False
        status, screen = request(SCREEN_PORT, '/vnc.html', deadline=deadline, max_bytes=8192, prefix=True)
        return status == 200 and b'noVNC' in screen
    except (OSError, ValueError, HTTPException):
        return False


# Guest children share the owned PRoot run. Bash also takes down the remaining
# children if QQ, the display, the viewer, or the bridge fails individually.
_LAUNCH = r"""
set -eu
umask 077
state=$1
cd /opt/SnowLuma
export HOME="$state/qq-home" XDG_CONFIG_HOME="$state/qq-home/.config"
export DISPLAY=:91 XAUTHORITY="$state/display/Xauthority"
unset SNOWLUMA_ACCEPT_EULA SNOWLUMA_ACCEPT_PRIVACY SNOWLUMA_DEV_MODE SNOWLUMA_DEV_WEBUI
export SNOWLUMA_WEBUI_HOST=127.0.0.1 SNOWLUMA_WEBUI_PORT="$2"
export SNOWLUMA_LOG_MAX_TOTAL_MB=64 SNOWLUMA_LOG_RETAIN_DAYS=7 SNOWLUMA_UPDATE_CHECK=0
pids=()
cleanup() {
    trap - EXIT TERM INT
    # Leave the X server alive while QQ handles SIGTERM and closes its profile.
    if [[ -n ${qq_pid:-} ]]; then
        kill "$qq_pid" 2>/dev/null || true
        for ((stop_try=0; stop_try<20; stop_try++)); do
            kill -0 "$qq_pid" 2>/dev/null || break
            sleep .1
        done
    fi
    if (( ${#pids[@]} )); then
        kill "${pids[@]}" 2>/dev/null || true
    fi
}
trap cleanup EXIT
trap 'exit 143' TERM
trap 'exit 130' INT
xauth -f "$XAUTHORITY" add "$DISPLAY" . "$(mcookie)"
Xvfb "$DISPLAY" -screen 0 720x1280x24 -nolisten tcp -auth "$XAUTHORITY" &
pids+=("$!")
for ((try=0; try<60; try++)); do
    if timeout 1 xdpyinfo >/dev/null 2>&1; then break; fi
    kill -0 "${pids[0]}" 2>/dev/null || exit 1
    sleep .2
done
if (( try == 60 )); then exit 1; fi
/opt/QQ/qq --no-sandbox &
qq_pid=$!
pids+=("$qq_pid")
x11vnc -display "$DISPLAY" -auth "$XAUTHORITY" -no6 -listen 127.0.0.1 -localhost \
    -rfbport "$4" -passwdfile "$state/screen-password" -forever &
pids+=("$!")
websockify --web=/usr/share/novnc "127.0.0.1:$3" "127.0.0.1:$4" &
pids+=("$!")
SNOWLUMA_WEBUI_BOOTSTRAP_PASSWORD="$(cat "$state/bootstrap-password")" /opt/kira-node/bin/node ./index.mjs &
pids+=("$!")
wait -n "${pids[@]}" || exit $?
# A child that exits successfully is still an unexpected bridge exit.
exit 1
"""


def official_command():
    return ['/bin/bash', '-c', _LAUNCH, 'snowluma-host', STATE_GUEST,
            str(PANEL_PORT), str(SCREEN_PORT), str(VNC_PORT)]


def uninstall(root, command, log, cancel):
    checkpoint(cancel)
    program = resume_program(root)
    _check_program(program)
    if not program.is_dir():
        raise SetupError('未找到本机 SnowLuma 程序')
    previous = program.with_name('SnowLuma.previous')
    if os.path.lexists(previous):
        _check_program(previous)
        _retire(previous, log)
    checkpoint(cancel)
    command(['/usr/bin/dpkg', '--remove', 'linuxqq'], log)
    # After dpkg commits, finish retiring the matching host program even on cancellation.
    _retire(program, log)
