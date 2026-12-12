"""Atomic publication of private UTF-8 records shared by the host and Android."""
from contextlib import suppress
import json
import os
from pathlib import Path
import tempfile

STATUS_LIMIT = 64 * 1024  # RuntimeFiles.JSON_LIMIT on Android.


def _encode(value):
    return json.dumps(value, ensure_ascii=False, separators=(',', ':')).encode('utf-8')


def _bounded_status(value):
    """Keep ownership, recovery flags and progress readable even with long diagnostics."""
    payload = _encode(value)
    if len(payload) <= STATUS_LIMIT:
        return payload
    # Only presentation strings can be shortened. Never mutate a running component.
    def shorten(record):
        return {k: v[:1024] + '…' if k in ('detail', 'error', 'transfer_label', 'version')
                and isinstance(v, str) and len(v) > 1024 else v for k, v in record.items()}
    status = shorten(value)
    if isinstance(status.get('components'), dict):
        status['components'] = {k: shorten(v) if isinstance(v, dict) else v
                                for k, v in status['components'].items()}
    payload = _encode(status)
    if len(payload) > STATUS_LIMIT:
        raise OSError('Runtime status exceeds Android reader limit')
    return payload


def write_json(path, value, *, durable=False):
    """Publish via an exclusive sibling. Failed writes leave the prior record intact."""
    path = Path(path)
    payload = _bounded_status(value) if path.name == 'status.json' else _encode(value)
    fd, name = tempfile.mkstemp(dir=path.parent, prefix='.' + path.name + '.', suffix='.tmp')
    try:
        with os.fdopen(fd, 'wb') as output:
            output.write(payload)
            if durable:
                output.flush()
                os.fsync(output.fileno())
        os.replace(name, path)
    except BaseException:
        with suppress(OSError):
            os.unlink(name)
        raise
