"""Decisions shared by initial startup and live controls. No I/O or process mutation."""
import json

from runtime_intent import COMPONENTS

MAINTENANCE_TARGETS = {'install': 'snowluma', 'update': 'snowluma', 'uninstall': 'snowluma',
                        'backup': 'kira', 'restore': 'kira'}
_START = ('start', 'restart', 'install')
_STOP = ('stop', 'uninstall')


def component_list(value):
    if not isinstance(value, list) or any(name not in COMPONENTS for name in value):
        raise ValueError('Invalid component selection')
    return list(dict.fromkeys(value))


def initial_maintenance(actions):
    if isinstance(actions, str):
        actions = json.loads(actions)
    if not isinstance(actions, list):
        raise ValueError('Invalid initial maintenance actions')
    pending = {}
    for item in actions:
        action = item.get('action') if isinstance(item, dict) else None
        target = MAINTENANCE_TARGETS.get(action) if isinstance(action, str) else None
        if not target or item.get('component') != target:
            raise ValueError('Invalid initial maintenance actions')
        pending[target] = action
    return pending


def validate_command(component, action):
    if component not in (*COMPONENTS, 'all') or not isinstance(action, str):
        raise ValueError('Unsupported component action')
    if action not in ('start', 'stop', 'restart'):
        target = MAINTENANCE_TARGETS.get(action)
        if target is None:
            raise ValueError('Unsupported component action')
        if component != target:
            label = 'Kira' if target == 'kira' else 'SnowLuma'
            raise ValueError(f'Only {label} supports {action}')


def desired_after(action):
    if action in _START:
        return True
    if action in _STOP:
        return False
    return None  # Maintenance retains the previous run decision.


def accepts(name, action, *, selected, installed, installing, desired, recovering):
    if action in _START and not selected:
        return False
    if name == 'snowluma':
        if action in ('start', 'restart', 'update') and not installed:
            return False
        if action == 'install' and (installed or installing):
            return False
    return action != 'start' or not desired or recovering


def intent_change(revision, blocked, wanted):
    change = {'revision': revision + 1}
    if wanted is not None:
        change.update(wanted=wanted, attempts=0,
                      blocked=blocked if blocked == 'cleanup_unconfirmed' else None)
    return change


def component_summary(values):
    running = [name for name, value in values.items() if value['state'] == 'ready']
    preparing = any(value['state'] in ('starting', 'stopping', 'updating', 'uninstalling') for value in values.values())
    failed = any(value['state'] == 'error' for value in values.values())
    phase = 'starting' if preparing else 'ready' if running else 'error' if failed else 'stopped'
    labels = {'kira': 'KiraAI', 'snowluma': 'SnowLuma'}
    detail = '、'.join(labels[name] for name in running) + ' 正在手机上运行' if running else '组件已停止'
    if preparing:
        detail = '正在准备组件；已启动的组件继续运行'
    elif phase == 'error' and values.get('kira', {}).get('state') == 'error' and values['kira'].get('error') == 'RuntimeNetworkRequiredError':
        return dict(state=phase, detail=values['kira']['detail'], stage='components', network_required=True)
    elif failed:
        detail += '；有组件失败，请查看对应日志'
    summary = dict(state=phase, detail=detail, stage='components')
    if not preparing:
        summary['progress'] = 100
    return summary
