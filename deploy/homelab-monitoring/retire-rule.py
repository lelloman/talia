#!/usr/bin/env python3
"""Preview/apply retirement of one removed rule's live bindings and collector.

The publisher only creates or preserves definitions for current rules, so
removing a rule from rules.json leaves its live bindings and collector behind.
This helper disables the rule's two bindings (infra-<rule>, infra-<rule>-input),
verifies they are inactive, then deletes its collector variable and monitor
instance (infra-<rule>). It refuses to delete a collector whose query does not
contain the given metric and reads every change back.
"""
import argparse
import json
import pathlib
import uuid

from deploy import MCP



class Rule:
    def __init__(self, name, metric):
        self.name, self.metric = name, metric
        self.collector = f'infra-{name}'
        self.bindings = (self.collector, f'{self.collector}-input')
        self.keys = (
            {'kind': 'variable', 'id': self.collector},
            {'kind': 'monitor_instance', 'id': self.collector},
        )


def save(directory, name, value):
    (directory / name).write_text(json.dumps(value, indent=2) + '\n')


def catalog_keys(client):
    keys, revision = [], None
    for kind in ('variable', 'monitor_instance'):
        cursor = None
        while True:
            args = {'kind': kind, 'limit': 100}
            if cursor:
                args['cursor'] = cursor
            page = client.tool('definitions_list', args)
            if revision is not None and revision != page['catalogRevision']:
                raise RuntimeError('Catalog changed during inventory; reread before cleanup')
            revision = page['catalogRevision']
            keys.extend(record['key'] for record in page['records'])
            cursor = page.get('nextCursor')
            if not cursor:
                break
    return revision, keys


def run(client, rule, backup, apply):
    backup.mkdir(parents=True, exist_ok=False, mode=0o700)
    config = client.tool('alerts_config', {})
    save(backup, 'alerts-before.json', config)

    bindings = {binding['id']: binding for binding in config['bindings']}
    disable = []
    for ident in rule.bindings:
        binding = bindings.get(ident)
        if binding is None:
            print(f'{ident}: not present', flush=True)
        elif not binding['enabled']:
            print(f'{ident}: already disabled at version {binding["version"]}', flush=True)
        else:
            disable.append(binding)

    revision, keys = catalog_keys(client)
    present = [key for key in rule.keys if key in keys]
    records = client.tool('definitions_read', {'keys': present})['records'] if present else []
    save(backup, 'definitions-before.json', records)
    monitor = next(
        (record for record in records if record['key']['kind'] == 'monitor_instance'),
        None,
    )
    if monitor is not None and rule.metric not in json.dumps(monitor['document']):
        raise RuntimeError(
            f'{rule.collector} collector does not contain {rule.metric}; refusing to delete'
        )
    if present:
        print(f'{rule.collector}: collector keys present: '
              + ', '.join(key['kind'] for key in present), flush=True)
    else:
        print(f'{rule.collector}: collector already absent', flush=True)

    for binding in disable:
        print(f'{binding["id"]}: would disable version {binding["version"]}', flush=True)
    if present:
        print(f'{rule.collector}: would delete {len(present)} collector definitions', flush=True)
    if not apply:
        return

    for binding in disable:
        disabled = {**binding, 'version': binding['version'] + 1, 'enabled': False}
        request = {
            'binding': disabled,
            'expected': binding['version'],
            'requestId': f'retire-{rule.name}-' + uuid.uuid4().hex,
        }
        save(backup, request['requestId'] + '.json',
             {'name': 'alerts_binding_save', 'arguments': request})
        client.tool('alerts_binding_save', request)
        print(f'{binding["id"]}: disabled as version {disabled["version"]}', flush=True)

    after = client.tool('alerts_config', {})
    save(backup, 'alerts-after.json', after)
    remaining = {binding['id']: binding for binding in after['bindings']}
    for ident in rule.bindings:
        binding = remaining.get(ident)
        if binding is not None and binding['enabled']:
            raise RuntimeError(f'{ident} is still enabled after cleanup')

    if present:
        change_set = {
            'expectedCatalogRevision': revision,
            'changes': [{'op': 'delete', 'key': key} for key in present],
        }
        save(backup, 'plan.json', change_set)
        valid = client.tool('definitions_validate', {'changeSet': change_set})
        save(backup, 'validation.json', valid)
        if not valid['valid']:
            raise RuntimeError(valid)
        request = {'changeSet': change_set,
                   'requestId': f'retire-{rule.name}-' + uuid.uuid4().hex}
        save(backup, request['requestId'] + '.json',
             {'name': 'definitions_save', 'arguments': request})
        client.tool('definitions_save', request)
        _, keys = catalog_keys(client)
        if any(key in keys for key in present):
            raise RuntimeError('Collector definitions still present after cleanup')
        print(f'{rule.collector}: collector deleted and read back as absent', flush=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--rule', required=True, help='the removed rule, e.g. LogErrorBurst')
    parser.add_argument('--metric', required=True,
                        help="a metric the rule's live collector query must contain")
    parser.add_argument('--backup', type=pathlib.Path, required=True)
    parser.add_argument('--apply', action='store_true')
    args = parser.parse_args()
    client = MCP()
    try:
        run(client, Rule(args.rule, args.metric), args.backup, args.apply)
    finally:
        client.close()


if __name__ == '__main__':
    main()
