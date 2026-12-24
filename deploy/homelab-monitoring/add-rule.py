#!/usr/bin/env python3
"""Preview/publish rules.json rules that are not live yet: only the named rules.

For each named rule it creates the `infra-<rule>` result variable and query
collector, and the `infra-<rule>` and `infra-<rule>-input` bindings, on the policies
deploy.py already published. It refuses a rule any of whose parts already exist,
and touches nothing else: no policies, no other rules' collectors or bindings, no
acknowledgements or evaluation state. Without --apply it only validates.
"""
import argparse
import json
import pathlib
import uuid
from deploy import MCP, changes, binding_params

ROOT = pathlib.Path(__file__).resolve().parent


def plan(rules, keys, bindings, policies, names):
    """The definition changes and bindings that publish the named rules."""
    by_name = {r['name']: r for r in rules}
    live_bindings = {b['id'] for b in bindings}
    live_policies = {p['id'] for p in policies}
    for shared in [dict(kind='variable_definition', id='infra-alert-result'),
                   dict(kind='monitor_definition', id='infra-alert-query')]:
        if shared not in keys:
            raise RuntimeError('Shared definition is not published; use deploy.py: ' + shared['id'])
    definitions, new_bindings = [], []
    for name in names:
        if name not in by_name:
            raise RuntimeError('Rule is not in rules.json: ' + name)
        rule = by_name[name]
        ident = 'infra-' + name
        mine = [c for c in changes([rule]) if c['key']['id'] == ident]
        for change in mine:
            if change['key'] in keys:
                raise RuntimeError('Already published: %s %s' % (change['key']['kind'], ident))
        params = binding_params(rule)
        for guard in [False, True]:
            bid = ident + ('-input' if guard else '')
            policy = 'infra-' + ('availability' if guard else params['severity'])
            if bid in live_bindings:
                raise RuntimeError('Binding already exists: ' + bid)
            if policy not in live_policies:
                raise RuntimeError('Policy is not published; use deploy.py: ' + policy)
            new_bindings.append(dict(id=bid, version=1, policy=policy, key=bid, params=params,
                inputs={'result': ident},
                labels={**rule['labels'], 'alertname': name, 'migration': 'talia'},
                every_ms=min(15000, rule['intervalMs']), enabled=True))
        definitions.extend(mine)
    return definitions, new_bindings


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--rule', action='append', required=True, help='rules.json rule name; repeatable')
    parser.add_argument('--backup', type=pathlib.Path, required=True)
    parser.add_argument('--apply', action='store_true')
    args = parser.parse_args()
    args.backup.mkdir(mode=0o700, parents=True, exist_ok=False)

    def save(name, value):
        (args.backup / name).write_text(json.dumps(value, indent=2) + '\n')

    rules = json.loads((ROOT / 'rules.json').read_text())
    client = MCP()
    try:
        config = client.tool('alerts_config', {})
        save('alerts-before.json', config)
        keys, cursor, revision = [], None, None
        while True:
            page = client.tool('definitions_list', {'limit': 100, **({'cursor': cursor} if cursor else {})})
            if revision is not None and revision != page['catalogRevision']:
                raise RuntimeError('Catalog changed during inventory; run again')
            revision = page['catalogRevision']
            keys.extend(x['key'] for x in page['records'])
            cursor = page.get('nextCursor')
            if not cursor:
                break
        definitions, bindings = plan(rules, keys, config['bindings'], config['policies'], args.rule)
        change_set = dict(expectedCatalogRevision=revision, changes=definitions)
        save('plan.json', dict(changeSet=change_set, bindings=bindings))
        valid = client.tool('definitions_validate', {'changeSet': change_set})
        save('validation.json', valid)
        if not valid['valid']:
            raise RuntimeError(valid)
        print(f'{len(definitions)} definitions and {len(bindings)} bindings to create, valid; '
              f'apply={args.apply}', flush=True)
        if not args.apply:
            return
        save('catalog-save.json', client.tool('definitions_save', {
            'changeSet': change_set, 'requestId': 'add-rule-' + uuid.uuid4().hex}))
        for binding in bindings:
            client.tool('alerts_binding_save', dict(binding=binding, expected=0,
                                                    requestId='add-rule-' + uuid.uuid4().hex))
        after = {b['id']: b for b in client.tool('alerts_config', {})['bindings']}
        save('alerts-after.json', after)
        for binding in bindings:
            got = after.get(binding['id'])
            assert got and all(got[k] == v for k, v in binding.items() if k != 'version'), \
                'Readback differs from the requested binding: ' + binding['id']
        print('Rules published and their bindings read back successfully', flush=True)
    finally:
        client.close()


if __name__ == '__main__':
    main()
