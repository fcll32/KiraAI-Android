"""Durable per-component intent and bounded recovery decisions."""

import os
from pathlib import Path
from runtime_records import write_json
from runtime_paths import read_private_json


COMPONENTS = ('kira', 'snowluma')
RECOVERY_DELAYS = (1, 4)
STABLE_SECONDS = 300
_EMPTY = {'wanted': None, 'revision': 0, 'attempts': 0, 'blocked': None}
_BLOCKERS = (None, 'startup_failed', 'outer_exit', 'retries_exhausted', 'cleanup_unconfirmed')


class RuntimeIntent:
    def __init__(self, path):
        self.path = Path(path)
        self.values = self._read()

    def _read(self):
        try:
            payload = read_private_json(self.path, 2048)
        except FileNotFoundError:
            return {name: dict(_EMPTY) for name in COMPONENTS}
        if not isinstance(payload, dict) or type(payload.get('schema')) is not int or payload['schema'] != 1:
            raise ValueError('Invalid runtime intent schema')
        values = payload.get('components')
        # Preserve stop/recovery decisions across the bridge key change.
        if isinstance(values, dict) and set(values) == {'kira', 'napcat'}:
            values['snowluma'] = values.pop('napcat')
        if not isinstance(values, dict) or set(values) != set(COMPONENTS):
            raise ValueError('Invalid runtime intent components')
        for value in values.values():
            if not isinstance(value, dict) or set(value) != set(_EMPTY):
                raise ValueError('Invalid component runtime intent')
            if (value['wanted'] is not None and type(value['wanted']) is not bool
                    or type(value['revision']) is not int or value['revision'] < 0
                    or type(value['attempts']) is not int or not 0 <= value['attempts'] <= len(RECOVERY_DELAYS)
                    or value['blocked'] not in _BLOCKERS):
                raise ValueError('Invalid component runtime intent values')
        return values

    def commit(self, changes):
        """The caller serializes decisions and retains the preimage on I/O failure."""
        values = {name: {**value, **changes.get(name, {})} for name, value in self.values.items()}
        if values == self.values:
            return
        write_json(self.path, {'schema': 1, 'components': values}, durable=True)
        self.values = values

    def stop_all(self):
        changes = {}
        for name, value in self.values.items():
            blocked = 'cleanup_unconfirmed' if value['blocked'] == 'cleanup_unconfirmed' else None
            if value['wanted'] is not False or value['attempts'] or value['blocked'] != blocked:
                changes[name] = {'wanted': False, 'revision': value['revision'] + 1,
                                 'attempts': 0, 'blocked': blocked}
        self.commit(changes)

    def consume_pending_stop(self):
        """Claim the pre-bridge Java stop without deleting a newer journal."""
        pending = self.path.with_name('manual-stop-pending')
        applying = self.path.with_name('manual-stop-applying')
        try:
            os.replace(pending, applying)
        except FileNotFoundError:
            if not applying.exists() and not applying.is_symlink():
                return False
        self.stop_all()
        applying.unlink()
        return True
