#!/usr/bin/env python3
"""Preview/apply policy source changes to existing infra policies only.

Only the `source` of `infra-availability` (availability.js) and `infra-warning` /
`infra-critical` / `infra-info` (condition.js) is compared and updated. Stages, delivery actions,
recovery, bindings, acknowledgements and evaluation state are preserved as live.
"""
import argparse
import json
import pathlib
import uuid
from deploy import MCP

ROOT = pathlib.Path(__file__).resolve().parent
SOURCES = {
    'infra-availability': 'availability.js',
    'infra-warning': 'condition.js',
    'infra-critical': 'condition.js',
    'infra-info': 'condition.js',
}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--backup', type=pathlib.Path, required=True)
    parser.add_argument('--apply', action='store_true')
    args = parser.parse_args()
    args.backup.mkdir(mode=0o700, parents=True, exist_ok=False)

    def save(name, value):
        (args.backup / name).write_text(json.dumps(value, indent=2) + '\n')

    client = MCP()
    try:
        config = client.tool('alerts_config', {})
        save('alerts-before.json', config)
        live = {p['id']: p for p in config['policies']}
        pending = []
        for ident, file in SOURCES.items():
            if ident not in live:
                raise RuntimeError('Policy is not published; use deploy.py: ' + ident)
            source = (ROOT / file).read_text()
            if live[ident]['source'] != source:
                pending.append({**live[ident], 'source': source, 'version': live[ident]['version'] + 1})
        save('plan.json', pending)
        print(f'{len(pending)} policy sources differ: ' + ', '.join(p['id'] for p in pending)
              + f'; apply={args.apply}', flush=True)
        if not pending or not args.apply:
            return
        for policy in pending:
            client.tool('alerts_policy_save', dict(policy=policy, expected=policy['version'] - 1,
                                                   requestId='policy-source-' + uuid.uuid4().hex))
        after = {p['id']: p for p in client.tool('alerts_config', {})['policies']}
        save('alerts-after.json', after)
        for policy in pending:
            assert after[policy['id']] == policy, 'Readback differs from the requested policy: ' + policy['id']
        print('Policy sources applied and read back successfully', flush=True)
    finally:
        client.close()


if __name__ == '__main__':
    main()
