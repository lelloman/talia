#!/usr/bin/env python3
"""Offline checks for add-rule.py's plan: only the named rule, never over live parts."""
import importlib.util
import json
import pathlib

ROOT = pathlib.Path(__file__).resolve().parent
spec = importlib.util.spec_from_file_location('add_rule', ROOT / 'add-rule.py')
add_rule = importlib.util.module_from_spec(spec)
spec.loader.exec_module(add_rule)

rules = json.loads((ROOT / 'rules.json').read_text())
shared = [dict(kind='variable_definition', id='infra-alert-result'),
          dict(kind='monitor_definition', id='infra-alert-query')]
policies = [dict(id='infra-warning'), dict(id='infra-critical'), dict(id='infra-info'),
            dict(id='infra-availability')]


def refused(*args):
    try:
        add_rule.plan(*args)
    except RuntimeError as error:
        return str(error)
    raise AssertionError('expected a refusal')


definitions, bindings = add_rule.plan(rules, shared, [], policies, ['PezzottifyBackupStale'])
assert [(d['key']['kind'], d['key']['id']) for d in definitions] == [
    ('variable', 'infra-PezzottifyBackupStale'), ('monitor_instance', 'infra-PezzottifyBackupStale')]
assert [(b['id'], b['policy']) for b in bindings] == [
    ('infra-PezzottifyBackupStale', 'infra-warning'),
    ('infra-PezzottifyBackupStale-input', 'infra-availability')]
assert bindings[0]['inputs'] == {'result': 'infra-PezzottifyBackupStale'}
assert bindings[0]['labels']['alertname'] == 'PezzottifyBackupStale'

live = shared + [dict(kind='monitor_instance', id='infra-PezzottifyBackupStale')]
assert 'Already published' in refused(rules, live, [], policies, ['PezzottifyBackupStale'])
assert 'Binding already exists' in refused(
    rules, shared, [dict(id='infra-PezzottifyBackupStale-input')], policies, ['PezzottifyBackupStale'])
assert 'not in rules.json' in refused(rules, shared, [], policies, ['NoSuchRule'])
assert 'Shared definition' in refused(rules, shared[:1], [], policies, ['PezzottifyBackupStale'])
assert 'Policy is not published' in refused(rules, shared, [], policies[:1], ['PezzottifyBackupStale'])
print('add-rule plan checks passed')
