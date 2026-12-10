#!/usr/bin/env python3
"""Preview/apply rules.json parameters (summary, description, severity, timing) to
the existing bindings of the named rules only.

deploy.py never touches existing bindings, so changed annotations reach a live
binding only through this helper. Bindings of rules not named on the command line,
policies, collectors, acknowledgements and evaluation state are untouched. The
binding's policy reference is immutable, so a severity change that would move a
rule to another policy is refused.
"""
import argparse
import json
import pathlib
import uuid
from deploy import MCP, binding_params

ROOT = pathlib.Path(__file__).resolve().parent


def plan(rules, bindings, names):
    by_name = {r['name']: r for r in rules}
    live = {b['id']: b for b in bindings}
    pending = []
    for name in names:
        if name not in by_name:
            raise RuntimeError('Rule is not in rules.json: ' + name)
        params = binding_params(by_name[name])
        for ident in ['infra-' + name, 'infra-' + name + '-input']:
            if ident not in live:
                raise RuntimeError('Binding is not published; use deploy.py: ' + ident)
            old = live[ident]
            if not ident.endswith('-input') and old['policy'] != 'infra-' + params['severity']:
                raise RuntimeError('Severity change needs a new binding, not a parameter update: ' + ident)
            if old['params'] != params:
                pending.append({**old, 'params': params, 'version': old['version'] + 1})
    return pending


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
        pending = plan(rules, config['bindings'], args.rule)
        save('plan.json', pending)
        print(f'{len(pending)} binding parameter sets differ: ' + ', '.join(b['id'] for b in pending)
              + f'; apply={args.apply}', flush=True)
        if not pending or not args.apply:
            return
        for binding in pending:
            client.tool('alerts_binding_save', dict(binding=binding, expected=binding['version'] - 1,
                                                    requestId='binding-params-' + uuid.uuid4().hex))
        after = {b['id']: b for b in client.tool('alerts_config', {})['bindings']}
        save('alerts-after.json', after)
        for binding in pending:
            assert after[binding['id']] == binding, 'Readback differs from the requested binding: ' + binding['id']
        print('Binding parameters applied and read back successfully', flush=True)
    finally:
        client.close()


if __name__ == '__main__':
    main()
