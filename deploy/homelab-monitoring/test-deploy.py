#!/usr/bin/env python3
"""Offline checks of the publisher's policy/binding documents; never touches Talia."""
import importlib.util
import json
import pathlib
import sys

HERE = pathlib.Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))
import deploy  # noqa: E402
spec = importlib.util.spec_from_file_location('update_binding_params', HERE / 'update-binding-params.py')
ubp = importlib.util.module_from_spec(spec)
spec.loader.exec_module(ubp)

rules = json.loads((HERE / 'rules.json').read_text())
dest = ['telegram-main']

# Existing severities keep exactly the documents the publisher produced before `info`.
legacy_action = lambda delay, repeat: dict(id='telegram', destinations=dest, delay_ms=delay, repeat_ms=repeat,
    until_ack=True, max_attempts=3, retry_ms=30000, expiry_ms=14400000)
for severity, delay, repeat in [('warning', 30000, 43200000), ('critical', 0, 14400000), ('availability', 30000, 43200000)]:
    doc = deploy.policy_document(severity, 5, dest, True)
    assert doc['id'] == 'infra-' + severity and doc['version'] == 5
    assert doc['stages'] == {s: dict(reset_ack=True, actions=[legacy_action(delay, repeat)]) for s in ['firing-a', 'firing-b']}, severity
    assert doc['recovery'] == [dict(id='recovered', destinations=dest, max_attempts=3, retry_ms=30000)], severity
    shadow = deploy.policy_document(severity, 5, dest, False)
    assert shadow['recovery'] == [] and all(s['actions'] == [] for s in shadow['stages'].values())
assert deploy.policy_document('availability', 1, dest, True)['source'] == (HERE / 'availability.js').read_text()
assert deploy.policy_document('critical', 1, dest, True)['source'] == (HERE / 'condition.js').read_text()

info = deploy.policy_document('info', 1, dest, True)
assert info['source'] == (HERE / 'condition.js').read_text()
for stage in info['stages'].values():
    (action,) = stage['actions']
    assert action['delay_ms'] == 0, 'FYIs go out immediately'
    assert 'repeat_ms' not in action, 'FYIs never repeat'
    assert action['until_ack'] is False
assert info['recovery'] == [], 'FYIs never send a recovery message'

assert {r['labels']['severity'] for r in rules} <= set(deploy.SEVERITIES), 'every rule severity has a policy'
by_name = {r['name']: r for r in rules}
assert deploy.binding_params(by_name['SSHAuthenticationFailureBurst'])['notify'] is False
assert 'notify' not in deploy.binding_params(by_name['NewSourceSSHKeyLogin'])
assert deploy.binding_params(by_name['NewSourceSSHKeyLogin'])['severity'] == 'info'

# update-binding-params touches only the named rule's bindings, and only when they differ.
def live(name, policy, description):
    params = {**deploy.binding_params(by_name[name]), 'description': description}
    return [dict(id='infra-' + name + suffix, version=3, policy=('infra-availability' if suffix else policy),
                 key='infra-' + name + suffix, params=params, inputs={'result': 'infra-' + name},
                 labels={}, every_ms=15000, enabled=True) for suffix in ['', '-input']]
bindings = live('UnexpectedSSHLogin', 'infra-critical', 'old text') + live('ServiceDown', 'infra-critical', 'old text')
pending = ubp.plan(rules, bindings, ['UnexpectedSSHLogin'])
assert [b['id'] for b in pending] == ['infra-UnexpectedSSHLogin', 'infra-UnexpectedSSHLogin-input']
assert all(b['version'] == 4 and b['params']['description'] == by_name['UnexpectedSSHLogin']['annotations']['description'] for b in pending)
assert pending[0]['policy'] == 'infra-critical' and pending[0]['labels'] == {}
current = live('UnexpectedSSHLogin', 'infra-critical', by_name['UnexpectedSSHLogin']['annotations']['description'])
assert ubp.plan(rules, current, ['UnexpectedSSHLogin']) == [], 'up-to-date bindings are left alone'
for names, bad in [(['NoSuchRule'], bindings), (['NewSourceSSHKeyLogin'], bindings),
                   (['UnexpectedSSHLogin'], live('UnexpectedSSHLogin', 'infra-warning', 'x'))]:
    try:
        ubp.plan(rules, bad, names)
    except RuntimeError:
        continue
    raise AssertionError(f'expected refusal for {names}')
print('Publisher checks passed: legacy policies unchanged, info policy is one-shot, binding updates are scoped.')
