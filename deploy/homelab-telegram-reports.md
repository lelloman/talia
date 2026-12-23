# Infrastructure checklist reports

[Definitions](homelab-telegram-reports.json) run at **09:00, 14:00 and 19:00
Europe/Rome**, including daylight-saving changes. Captured versions are **15, 14, 14**.

The checklist contains Homelab, VPS-EU, VPS-US, LelloAuth, Knot Resolver,
Pezzottify, Pezzottflix, SimpleAI, LelloStore and Crumbles.
Simple Agents was decommissioned and is no longer checked.
Backups and TLS certificates are excluded until real checks are configured;
Observo is also excluded. Host checks aggregate their metrics;
services have their own entries instead of being repeated under Homelab.

Healthy items display only `✅ Name`. Anomalies display `⚠️ Name — WARN` or
`❌ Name — ERR`, measured problems, and a short item-specific AI assessment.
The headline is `Infra report: 🟢 nominal`, `Infra report: 🟡 warning`, or
`Infra report: 🔴 error` according to the worst measured item. A single blank line
separates it from the items; there is no Checklist heading. Telegram uses colored
circle emoji because text colors are unavailable.

## Deterministic checks

- Hosts: current exporter reachability, CPU and memory (warning at 90%), disk free
  (warning below 10%), rolling 24-hour scrape availability (warning below 99%).
  A down exporter is Error, not proof that the host itself is offline. Expected
  mounts are `/`, `/boot/efi`, `/mnt/external` on Homelab and `/` on each VPS.
  All other reported persistent mounts are checked too. Missing required data is
  Warning. Dependent current measurements are suppressed when the host exporter
  is down/unknown. VPS systemd services explicitly reporting failed state are Error.
- Per-host internet: separate external DNS and HTTPS probes must originate from
  that host; missing probes are Warning. A probe failure is described specifically,
  not as proof of a general internet outage.
- LelloAuth, Knot Resolver, Pezzottify, Pezzottflix and SimpleAI:
  current scrape reachability and rolling availability. Down is Error; missing
  reachability/availability is Warning. Scraping does not establish full application
  health or successful authenticated user workflows.
- Knot Resolver: SERVFAIL response ratio over 15 minutes warns above 1%.
- Pezzottify: HTTP 5xx ratio over 15 minutes warns above 1%; unavailable ratio warns.
- SimpleAI: `simpleai_up` must be 1; this does not run a synthetic inference.
- LelloStore and Crumbles: direct JSON health endpoints must return successful
  HTTP responses and `status: healthy` or `status: ok`. Transport/HTTP failure is
  Error; an unexpected status is Warning. Sources are `report-lellostore` at
  `http://lellostore:8080` (`/health`) and `report-crumbles` at
  `http://crumbles:8080` (`/api/health`), with 8-second timeout and 16-KiB limit.

## Coverage

Per-host internet collectors are deployed and verified; see
[connectivity checks](host-connectivity/README.md). The `extras` query reads only
`talia_report_probe_success` and `talia_report_probe_checked_timestamp_seconds`,
labeled by host and check kind. Collection timestamps older than 120 seconds are
rejected even when Prometheus continues scraping an old file.

Backups and TLS certificates were removed at the user's request because their
collectors were not configured. They produce neither checklist items nor AI
assessment inputs. Service signal unions match on `(__name__, job, instance)` so
distinct metrics with otherwise identical labels remain present.

## Conditional assessment

`facts` computes states and measured problems. `issues` selects only anomalous
items. The analysis condition `ctx => ctx.steps.issues.value.items.length > 0`
skips inference altogether when every item is healthy. Otherwise the configured
**code:smart** model receives only the anomaly evidence and returns a JSON list
keyed by exact item ID. Each assessment appears under that item; there is no
separate generic interpretation. AI prose cannot change deterministic severity.

Invalid JSON, missing item assessments or inference failure preserves measured
findings and shows an assessment-unavailable note. Unknown/healthy item IDs are
never rendered. Prompts treat input text as evidence, not instructions. The
assessment is advisory and cannot establish a cause that the checks did not measure.

All collection steps are optional so a source failure can produce an explicit
item result. Transformation/composition remain required; their failure fails the
run. Automatic engine-failure notifications are not supported. The deadline stays
20 minutes, including model wake/loading; the renderer appends period and run ID.

## Reproduce and edit

The destination is redacted as `telegram-CHAT_ID` in Git. Read current definitions
before saving, preserve later edits, use the current version as `expected`, increment
version, and use stable request IDs for retries. Provision the two HTTP sources
above alongside `homelab-prometheus` before importing. The JS source files
[checks](report-checklist-facts.js) and [composer](report-checklist-compose.js) are
mirrored into all three JSON definitions.

This version requires engine support for analysis `when`. False records `skipped`
without an AI run. Existing definitions without a condition remain unconditional.
New installations should save disabled, preview with `send:false`, inspect the
result, then enable. Sending a preview is a separate explicitly requested operation.

## Verification — 2026-09-25

- All 148 engine library tests passed, including conditional skip with zero HTTP
  inference requests, selected input isolation, invalid-condition handling and
  completed-inference reuse after restart.
- `node deploy/test-host-reports.cjs` covers all 11 current items, healthy compact output,
  thresholds, missing coverage, severity precedence, host aggregation, per-item
  assessment placement and malformed AI output fallback.
- Unsent live preview `report-38be259e5ded107a17f041d4ffab4ef0` completed all 14
  steps using **code:smart**. Six items were healthy; seven warned about missing
  evidence. Each warning received its own assessment. No Telegram preview sent.
- Engine image: `registry.homelab:5000/talia:checklist-20260925`, registry digest
  `sha256:84af8ff9d7bd3c5d91c0c9fe210b0a4a96b91db6be765749a907ed932df5a905`.
  Databases were backed up before restart as `*.before-checklist-20260925.sqlite3`
  in the persistent Talìa data directory. The image was built from the tested local
  working tree; it is not identified as a committed Git revision.


## Connectivity repair — 2026-09-25

Versions 9, 8, 8 consume actual per-host DNS/HTTPS checks with collection timestamps.
The [collector installation](host-connectivity/README.md) is deployed on all three
hosts. Final unsent preview `report-1184dfd037f90566588a18ff7ec8a197` completed all
14 steps and showed Homelab, VPS-EU and VPS-US OK. `code:smart` assessments also
succeeded. The [earlier HTTP 500 investigation](simple-ai-500-20260925.md) traced
that separate failure to a wake timeout shorter than idle-manager's retry cycle.


## Removed unconfigured items

Versions 10, 9, 9 remove Backups and TLS certificates and their unused metric
queries from all three schedules. Live definitions were read back and verified;
local checklist checks pass with 11 entries.


## Report corrections — 2026-09-26

Versions 11, 10, 10 fix the signal query unions that hid Pezzottify's HTTP error
ratio and Simple Agents' exhausted-recovery gauge. Live Prometheus validation at
the 14:00 report timestamp and at update time returned all five expected signals.
The unsent preview `report-0e3753e021494cf07bfc70f71c8623cd` completed with all
11 checklist items healthy and skipped AI assessment.

The engine footer displays `25 Sep 2026, 14:00 CEST – 26 Sep 2026, 14:00 CEST`,
followed by the run ID on a new line. Calendar reports use their configured time
zone; interval and unscheduled reports use UTC. Milliseconds and the Period label
are omitted in both text and HTML.

Deployed image: `registry.homelab:5000/talia:report-fix-20260926`, digest
`sha256:723b6fd2781c86e62f8ce74ed320bac1cc9411956cc83d5e32523c373c0645da`.
The image uses this working tree (not a committed revision). Compose override:
`/tmp/talia-report-fix-20260926.yml` on homelab; the base Compose file still uses
`latest`, so future deployments must include this change to retain the footer.
Both SQLite backups (`*.before-report-fix-20260926.sqlite3`) passed integrity checks.
All six report tests and local checklist checks passed. Final unsent preview
`report-cf1c8941f91afd199f93fb51d534f2e9` completed with all 11 items healthy,
the new Rome-time footer, and no deliveries.


## Compact report layout — 2026-09-26

The footer shows the start and end on separate lines, formatted as
`Fri 25 Sep 2026 14:00 CEST` and `Sat 26 Sep 2026 14:00 CEST`, followed by
the run ID. Calendar report dates use the configured time zone. Empty summaries
and section headings no longer add extra blank lines or an empty HTML heading.

Versions 12, 11, 11 are deployed with image
`registry.homelab:5000/talia:report-layout-20260926` (digest
`sha256:7ebefb18fa0610269ee171faa31ea0ca5f572fd4aff0f7bd222e2353427ec071`).
The deployment uses `/tmp/talia-report-layout-20260926.yml` on homelab. Both
`*.before-report-layout-20260926.sqlite3` backups passed integrity checks.
All six report tests and the local checklist checks passed. Unsent preview
`report-a411ca19b3be6dc424ea8f6346ff4ff5` verified the heading, single blank line,
unlabeled checklist, separate date lines and run ID; all 11 items were healthy.


## Sleep-managed Pezzottify — 2026-10-15

Pezzottify now runs on Boxo (`192.168.1.34:9091`), which idle-manager suspends after
five idle minutes. The checklist previously looked up the retired
`pezzottify-server:9091` target and reported missing reachability data.
The reachability step now also returns `idle_manager_node_state`. While Boxo is
off, waking, suspending or suspended, the Pezzottify item is healthy without
measurements. Its 24-hour availability counts only settled awake time (awake or
idle, no state change in five minutes). No settled awake time is not a warning.
An unknown Boxo state checks Pezzottify normally.

`update-report-checks.py` replaces only the reachability, availability and facts
steps and requires the live versions to be the ones this change is based on
(12, 11, 11 → 13, 12, 12). The live composer is newer than the checked-in copy and
is preserved.

```sh
python3 deploy/update-report-checks.py --backup /private/report-checks-preview
python3 deploy/update-report-checks.py --backup /private/report-checks-applied --apply
```

## Simple Agents decommissioned — 2026-10-21

Versions 14, 13, 13 remove the Simple Agents checklist item and its
`simple_agents_*` signal queries. The checklist now has 10 items. Only the
`signals` and `facts` steps changed.

## Pezzottify and Pezzottflix on penso1 — 2026-12-23

Versions 15, 14, 14 check both services on penso1 (`192.168.1.45:9091/9092`,
idle-manager node `penso1`), where they run since 2026-12-03/04. The checklist
still looked for them on Boxo: with Boxo asleep they were skipped as sleeping, and
with Boxo awake (CI moved there on 2026-12-20) they were missing, so reports warned
"Service reachability data is missing or stale".

Settled awake time now also excludes the five minutes before a state change.
penso1 drops off the network about a minute before idle-manager reports it
suspending, so each sleep cost one failed scrape and kept Pezzottify's 24-hour
availability just under 99%. Measured on 2026-12-23 with Prometheus 2.48 (negative
offsets are supported): 98.94% before, 100% after, for both services.
Only the `availability` and `facts` steps changed.
