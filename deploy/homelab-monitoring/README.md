# Homelab monitoring

Published 2026-10-07. Talìa owns 38 monitoring conditions: 27 Prometheus query
rules plus 11 conditions derived from the hourly host health probe. Each
condition has a scheduled Prometheus query and a separate input-availability alert.
The existing Git workspace policy is unchanged: 81 bindings total in production.

`rules.json` is the reviewable source inventory, including original PromQL,
threshold durations, collection intervals, severity and message templates. The
US security heartbeat expression now detects missing collectors on both VPSes.
Prometheus remains the scraper/time-series store; it no longer evaluates alert rules
or forwards them to Alertmanager. No Talìa binary or dashboard rebuild was required.

## Native definitions

- `collect.js`: bounded vector queries, finite-value checks, explicit rejection of
  partial/warning results, original labels and sampled values.
- `condition.js`: independent pending duration per label set, latched firing until
  a fresh query proves recovery, and reset pending durations after collection gaps.
- `availability.js`: a separate warning after five continuous minutes of unavailable/stale input.
- `deploy.py`: version-guarded MCP publishing, live definition backups, existing
  approved destination lookup, and shadow/notification configuration.

One Talìa occurrence groups all affected series for an alert name, matching the
previous Alertmanager grouping by alert name/severity. Acknowledgement therefore
applies to that group. New/changed affected membership changes stage and resets
acknowledgement so new problems are not hidden behind an earlier acknowledgement.
Full label/value evidence is in `engine_read` on `infra-ALERT_NAME`; notification
messages are bounded. Critical alerts notify immediately and repeat every four hours;
warnings wait 30 seconds and repeat every twelve hours. Acknowledgement stops repeats.
Recovery sends once. Info conditions (`infra-info` policy) are FYIs: one immediate
message per new occurrence or new affected member, no repeat, nothing to acknowledge
and no recovery message. Delivery retries, silences and history are owned by Talìa.

Notification tuning applied 2026-10-15 kept aggregate log counts and ordinary
runner-capacity and queue-wait conditions in Talìa without Telegram firing or
recovery messages. Those conditions have since been retired. SSH authentication
failure bursts remain monitoring-only; service/database failures, security
conditions and missing monitoring data notify as before.

Simple Agents was decommissioned on 2026-10-21. Its three conditions
(`SimpleAgentsRunnerDisconnected`, `SimpleAgentsCapacityExhausted`,
`SimpleAgentsSessionNoProgress`) were removed from `rules.json`; their live
bindings were disabled and their collectors deleted.

Grafana, Loki and Alloy were retired on 2026-10-22, so the host health probe no
longer exports `talia_health_log_errors_1h`. `LogErrorBurst` was removed from
`rules.json`; the publisher does not remove existing live entries, so retire its
bindings and collector with the guarded helper:

```sh
python3 deploy/homelab-monitoring/retire-rule.py --rule LogErrorBurst \
  --metric talia_health_log_errors_1h --backup /private/log-error-preview
python3 deploy/homelab-monitoring/retire-rule.py --rule LogErrorBurst \
  --metric talia_health_log_errors_1h --backup /private/log-error-applied --apply
```

The helper disables `infra-<rule>` and `infra-<rule>-input`, reads them back as
disabled, then deletes only the `infra-<rule>` variable and collector after
checking its query still names the given metric. It saves the original
configuration and requests, reads the deleted keys back as absent, and is safe
to rerun. `python3 deploy/homelab-monitoring/test-retirement.py` checks the
preview, apply, repeat and mismatched-collector paths against a local fixture.

farlab's ScT T7 mirror was removed on 2026-12-14 (the T7 holds only ScT's
PostgreSQL catalog, not backup content). `FarlabSctMirrorFailed` and
`FarlabSctMirrorStale` were removed from `rules.json` and retired the same way,
with `--metric farlab_sct_mirror_last_ok` and
`--metric farlab_sct_mirror_last_complete_timestamp_seconds`.

`PeppinoHighErrorRate` and `PeppinoReadinessFailing` were removed on 2026-12-23
(Peppino was retired on 2026-12-12). Retire their live copies with `retire-rule.py`,
`--metric peppino_http_requests_total` and `--metric peppino-ready` respectively.

The publisher preserves existing live overrides on redeployment; update binding
parameters explicitly to apply changed defaults.

`ServiceDown` ignores targets on the hosts idle-manager tracks (Boxo, penso1, penso2,
gpu-server-rtx, strix-halo-01, strix-halo-02 and the workstation; the last four added
2026-12-23) while it reports that node off, waking, suspending or suspended, and for
five minutes after, so an idle suspend or power-off is not reported as its services
being down. Changes between awake and idle do not count: a failure while the node is
awake still alerts, as does any target when the idle-manager metric is missing. A host
that dies unexpectedly is also reported as off by idle-manager, so it does not alert.

The `DiskSpace*` rules keep using a host's last measurement, up to seven days old, while
its exporter is unreachable. Otherwise each power-off would send a recovery and each
wake a new alert for the same full disk. Once the exporter answers, only current
values count. Since 2026-12-28 all three rules cover only hosts with resident services,
listed by Prometheus job: homelab, both VPSes, farlab, naplab and penso1. Compute and CI
hosts (Boxo, penso2, gpu-server-rtx, both strix-halos, the workstation) do not alert. Add
the job of a new service host to the three queries.

Apply query-only changes from `rules.json` with
`update-queries.py`; it touches only collectors whose query differs:

```sh
python3 deploy/homelab-monitoring/update-queries.py --backup /private/query-preview
python3 deploy/homelab-monitoring/update-queries.py --backup /private/query-applied --apply
```

`ServiceDown` waits five minutes (`forMs` 300000) before firing. The original
one-minute duration flapped on 2026-11-05/06: host CPU saturation made the
simple-ai metrics scrape exceed Prometheus's ten-second timeout for 30 to 170
seconds at a time while the container stayed healthy, producing fifteen
firing/recovery pairs in sixteen hours. The live `infra-ServiceDown` binding was
updated to version 2 with the same value on 2026-11-06; the publisher preserves
it on redeployment.

Failed SSH authentication bursts are monitoring-only (`notify: false`): both
firing and recovery messages are suppressed while measurements and alert history
remain available. Unexpected successful logins, security-file changes, and missing
SSH monitoring data retain their notifications. Existing bindings preserve live
overrides on redeployment; update their parameters explicitly to apply this default.

These are native queries and policies, not an Alertmanager forwarding bridge.
Missing data freezes the affected condition and surfaces the separate input warning;
it cannot silently resolve an incident. The host-health producer also has a 65-minute
stale deadline, independent of Prometheus's ability to scrape its old textfile.

## Publishing

Run from a machine with the established `ssh homelab` operator access. The publisher
uses `docker exec talia talia-mcp` with the mounted operator credential; it never
reads that credential into command output or committed files. It requires exactly
one enabled, approved Telegram destination.

```sh
node deploy/homelab-monitoring/test-policies.mjs
node deploy/homelab-monitoring/test-ssh-login-fyi.mjs
python3 deploy/homelab-monitoring/test-deploy.py
python3 deploy/homelab-monitoring/deploy.py --backup /private/new-shadow-backup
# After comparing shadow results, execute the host cutover and enable delivery:
python3 deploy/homelab-monitoring/deploy.py --enable-delivery --backup /private/new-cutover-backup
```

Default publishing disables delivery for the migration policies, including on an
already-live installation. Do not run it casually as a status check. Existing binding
parameters/state are preserved. Definition differences fail unless explicitly allowed
with `--update-definitions`; inspect the backed-up current definitions first. All
new writes use current catalog/policy versions and recorded request IDs. On uncertain
MCP outcomes, inspect `operation_status` before retrying.

Production deployment files, health.db compatibility, the independent Talìa-outage
watchdog, verified findings, backup locations and rollback are documented in the
[homelab cutover runbook](../../../homelab/talia/migration/README.md).

## Evidence

Pure-policy checks cover threshold duration, independent label sets, new affected
members, immediate SSH alerts, recovery, sampling gaps and unavailable input. The
live engine validated all catalog changes and ran the native rules in shadow before
delivery was enabled. All 81 evaluations were error-free after cutover. Real active
incident and recovery notifications were recorded as `sent`; no synthetic delivery
test was submitted. Existing host dashboards/reports and their assignments were preserved.

Known pre-existing probe limitations now appear as findings: broken Promtail Docker
discovery, insufficient host access to LelloAuth's DB, and a Favzetto read-only SQLite
failure. The new US security collector preserves its initial historical detections
while allowing only the documented Meteonesto sync account/source for future checks.

## Track embedding sync (2026-11-09)

`TrackEmbeddingSyncFailed` (warning) fires when Pezzottify's
`track_embedding_sync` job recorded a `failed`, `panic` or `timeout` execution in
the last 26 hours. The job now fails a run that hit errors and stored no
embeddings; inputs Simple-AI rejects (files over the runner size limit) do not
count. It had silently stored nothing for weeks because the runners' MusicFM
environment was missing. Pezzottify starts every job's execution series at zero
on registration, so the first failure after a restart is a visible increase.
Publishing it adds one condition and one input guard.

Since 2026-12-29 the rule also counts `queue_timeout`: runs that gave up waiting for
a job slot and never started. Six of the seven nightly runs from 12 to 18 December
ended that way without an alert. The description now points to the run's error first,
because contention inside Pezzottify fails the job without involving Simple-AI. Apply
it to the live rule with `update-queries.py` (query) and
`update-binding-params.py --rule TrackEmbeddingSyncFailed` (description).

## Notification noise reduction (2026-11-19)

A homelab reboot at 05:00 sent 41 "monitoring input recovered" messages for input
alarms that were never delivered: the guards counted Talìa's own downtime as stale
input, opened immediately on restart and resolved 15 seconds later, before their
30-second firing delay. Two changes stop this:

- The engine sends a recovery notice to a destination only when a firing notice for
  the same occurrence was attempted there. Incidents that resolve before their first
  notice (delayed actions, silences, startup gaps) stay silent on recovery as well.
- `availability.js` requires five minutes of continuously observed unavailable input,
  and an evaluation gap of more than a minute (restart) restarts that clock.

Apply policy source changes with the guarded helper, which preserves live stages,
actions, recovery and bindings:

```sh
python3 deploy/homelab-monitoring/update-policy-sources.py --backup /private/policy-preview
python3 deploy/homelab-monitoring/update-policy-sources.py --backup /private/policy-applied --apply
```

## SSH key logins from new sources (2026-12-10)

The home public address is dynamic; each change raised the critical, 24-hour
`UnexpectedSSHLogin` on both VPSes for the homelab `talia-metrics` forwarding
account and the administrator's own root key logins. The host monitor
(`homelab/monitoring/security`) now splits successful logins:

- Any non-public-key login (password, keyboard-interactive, ...) from any source:
  `*_security_unexpected_ssh_login_*`, critical `UnexpectedSSHLogin`, unchanged.
- A public-key login from outside the allowed sources, the first time the host sees
  that account@source pair (pairs expire after 90 days unused, at most 256 kept):
  `*_security_new_source_key_login_timestamp_seconds{user,source}`, which only
  carries the latest such event. `NewSourceSSHKeyLogin` (severity `info`) sends one
  message naming the host, account and address, stays active for 15 minutes and
  clears without a recovery message. A second new pair while it is active is a new
  affected member and sends its own message.

Accepted trade-off: a stolen key used from a new address now produces only this FYI.

`info` rules bind to a new `infra-info` policy (same `condition.js`): an immediate
Telegram action without `repeat_ms` or `until_ack`, and no recovery actions.
`deploy.py --enable-delivery` creates it with the new rule's collector and bindings.
Existing bindings keep their live parameters, so apply the changed
`UnexpectedSSHLogin` description with the guarded helper, which only touches the
named rules' bindings:

```sh
python3 deploy/homelab-monitoring/update-binding-params.py --rule UnexpectedSSHLogin --backup /private/binding-preview
python3 deploy/homelab-monitoring/update-binding-params.py --rule UnexpectedSSHLogin --backup /private/binding-applied --apply
```

To publish a rule added to `rules.json` on an installation that is already live,
use the guarded helper rather than `deploy.py` (which re-saves every policy and
turns delivery off unless given `--enable-delivery`). It creates only the named
rules' collector, result variable and both bindings, on the live policies, and
refuses a rule any part of which already exists:

```sh
python3 deploy/homelab-monitoring/add-rule.py --rule PezzottifyBackupStale --backup /private/add-preview
python3 deploy/homelab-monitoring/add-rule.py --rule PezzottifyBackupStale --backup /private/add-applied --apply
```

The five Pezzottify and Pezzottflix backup rules (`PezzottifyBackupStale`,
`PezzottifyCatalogBackupStale`, `PezzottifyMediaBackupStale`,
`PezzottflixBackupStale`, `PezzottflixMediaBackupStale`) were in `rules.json` but
never published; they went live this way on 2026-12-24. Offline check:
`python3 deploy/homelab-monitoring/test-add-rule.py`.

Checks: `node deploy/homelab-monitoring/test-ssh-login-fyi.mjs` and
`python3 deploy/homelab-monitoring/test-deploy.py` (offline; the latter also pins
the warning, critical and availability policy documents to their previous shape).
