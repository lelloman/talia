# Native notifications through UnifiedPush

Talìa sends report results and incident transitions to the Android app as standard
Web Push messages delivered by a UnifiedPush distributor. LelloStore is the expected
(and preferred) distributor; its contract is
[UnifiedPush through LelloStore](../../lellostore/docs/SHARED_ANDROID_NOTIFICATIONS.md).
LelloStore's former custom push API and Binder SDK no longer exist, and nothing from
that integration (sender credential, invitation, enrollments) carries over.

## Engine configuration

The integration is disabled unless `TALIA_NATIVE_PUSH_FILE` names a private,
operator-owned JSON file (read once at startup; the key file is re-read on use):

```json
{
  "private_key": "/run/talia/native-push.pem",
  "subject": "mailto:operator@example.com",
  "allowed_origins": ["https://store.lelloman.com"]
}
```

- `private_key`: a persistent P-256 VAPID private key in PEM. Generate it once with
  `openssl ecparam -name prime256v1 -genkey -noout -out native-push.pem` under a
  private umask and mount it read-only, readable by container UID 65532. It can be the
  browser Web Push key, but a separate key keeps LelloStore's approval independent.
- `subject`: the VAPID `sub` claim, `mailto:` or an `https:` URL.
- `allowed_origins`: exact HTTPS origins accepted for device endpoints, normally
  LelloStore's `PUSH_PUBLIC_BASE_URL`. There is no browser push service default.
  Distributors on a non-default port are not supported (the VAPID audience omits ports).

Native notifications require the OIDC deployment configuration. Startup fails if the
file or key is invalid. The obsolete `TALIA_STORE_NOTIFICATIONS_FILE` is ignored with a
warning; remove it and its mount.

Print the public key to approve with
`openssl ec -in native-push.pem -pubout -outform DER | tail -c 65 | basenc -w0 --base64url | tr -d '='`.
Approve it in LelloStore under **Administration → Notifications** (server name
`Talìa`). Private keys never leave the engine host. Replacing the key requires
approving the new public key; devices re-register automatically (see below), then
revoke the old key in LelloStore.

## Android flow

Settings → **Enable notifications** asks `/native/notifications` (`op: config`) for the
engine's VAPID public key, prefers LelloStore among installed distributors, and
registers through the official UnifiedPush connector (`org.unifiedpush.android:connector`).
When the distributor returns an endpoint, the app sends it with the connector's
`p256dh`/`auth` keys (`op: enroll`, optionally `replaces` with the previous
subscription after an endpoint change). Disable unregisters from the distributor and
withdraws the subscription (`op: disable`). Sign-out unregisters locally; the engine
drops subscriptions whose session ended or whose owner lost administrator access within
about two minutes. Endpoint changes and distributor-side unregistration are reported
the next time the signed-in app refreshes. About every six hours the app also asks
whether its subscription is still active (`op: config` with `subscription_id`) and
registers again with the current key if the engine dropped it.

The connector decrypts messages. Reports post on the `reports` channel and open the
report run. Incidents post on the high-importance `incidents` channel and open
Overview; a later inactive or acknowledged state for the same incident withdraws the
posted notification. LelloStore needs Shared notifications enabled, a signed-in account
and unrestricted battery use; Talìa needs its notification permission.

## Delivery

Migration 024 replaces migration 019's tables. Subscriptions store the endpoint,
`p256dh`, `auth`, the VAPID key they were registered with, owner and session hash.
SQLite triggers still write notifications transactionally with report/incident state,
one outbox row per subscription. Report previews do not publish. A newer incident state
supersedes a queued older one locally and through the `Topic` header.

| Message | Urgency | TTL | Topic |
| --- | --- | --- | --- |
| `report.completed` | normal | 7 days | none |
| `incident.state` | high | 1 day | derived from the incident key |

Each request is RFC 8291 `aes128gcm` with RFC 8292 VAPID, without redirects. The
plaintext stays under 3,000 bytes (the summary is shortened). 2xx marks the message
sent; 404/410 delete the subscription and its queue; 429/5xx and transport errors
retry with backoff (or `Retry-After`), at most 12 attempts and never past the TTL;
other statuses fail the message. Final rows keep no content and are pruned after 30
days. Endpoints are delivery capabilities: they are never logged or returned.
Both LelloStore's server and its Android app see routing metadata but not content.

## Paravoid shell

The connector contributes a receiver, an exported service and an Activity, and Talìa
declares `TaliaPushService`; the old SDK's receiver service is gone. This changes the
installed manifest, so it needs a new shell generation (APK 9). Build it with
`-PparavoidNewShell=true`, export and review its baseline into
`android/paravoid-baselines/apk-9`, and point the default `baselineDirectory` at it
before ordinary payload builds. It cannot ship as a payload-only update to APK 8.
