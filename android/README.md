# Talìa Android

Native Compose application shell with LelloDesign's actual scaffold, drawer,
account and section components. Appearance lives in Settings and persists across
launches. Paravoid's shell-owned update controls are accessible from Settings.

Native sign-in and the live Overview are implemented, with encrypted session
storage, service sample freshness, recent reports, and explicit failure states.
They require the matching native API endpoints to be deployed. Report execution,
chat, automation and the Rust runtime are not connected yet.
See `../docs/android-native-api.md` for authentication, scope and validation.
The gateway integration and new shell onboarding are documented in
[`android-remote-access.md`](../docs/android-remote-access.md).

## Build

Requirements: JDK 17, Android SDK 36 with build-tools 36.1.0 and an Android API 30+ device.
No sibling checkout is needed. LelloDesign Compose (`com.lelloman:lellodesign-compose`) and
the homelab access gateway client (`it.lelloman.homelab:access-gateway-client`) come from
Fucina's private Maven registry, `https://fucina.homelab/api/packages/lelloman/maven`.
The consumer token is read from `FUCINA_MAVEN_TOKEN`, else the file named by
`FUCINA_MAVEN_TOKEN_FILE`, else `~/.config/fucina/lellodesign-maven-consume.token`.
Paravoid is not a local checkout either: `paravoidVersion` in `gradle.properties` pins a
`github.com/lelloman/paravoid-android` commit, resolved from JitPack as
`com.github.lelloman.paravoid-android:*`. To move to a newer Paravoid, change that
commit, read its `CHANGELOG.md` entries and rebuild against the shell baseline.
Notifications use the official UnifiedPush connector from Maven Central.

```sh
export ANDROID_HOME="$HOME/Android/Sdk"
./gradlew :app:assembleNormalDebug :app:testNormalDebugUnitTest
../scripts/publish-android-to-lellostore.sh --build-only
../scripts/publish-android-to-lellostore.sh --dry-run --json
```

The normal package is `com.lelloman.talia.normal`; the production Paravoid package
is `com.lelloman.talia`, version 0.1.2 (3), payload version 5. They can be
installed side by side. Paravoid uses complete packaging, embedded bootstrap,
APK-grant Store delivery, explicit update controls and default crash recovery.
Since APK 5, updates are checked and downloaded automatically and staged with a restart prompt; the LelloStore app can also wake Talìa through Paravoid's local update trigger (trusted caller `com.lelloman.store`, pinned to its release certificate). Payload-only R8 shrinking,
optimization and obfuscation are enabled via `minifyPayload`. Standard AGP
minification and resource shrinking remain disabled for Paravoid compatibility.
The build collects external dependencies' consumer rules and applies
`app/payload-rules.pro` for reflection entry points. Keep the exact
`payload-mapping.txt` alongside each released VPK for crash decoding.

## Signing and trust

Create the local app identity once:

```sh
../scripts/setup-android-signing.py --store-trust /path/to/store-public-trust.json
```

This imports only the Store's public head/grant keys, generates separate APK
and VPK RSA-3072 keys, and writes private configuration under
`~/.config/talia/paravoid-release/` and ignored `signing.properties`. It refuses
to overwrite existing configuration. Back up these files securely; loss of the
APK key prevents compatible APK updates. Do not commit keys or passwords.
If interrupted during initial generation, inspect the partial files before any
manual repair; the tool deliberately does not silently regenerate identity.

The new APK 3 baseline is pinned in `paravoid-baselines/apk-3` and used by
default. APK 2's published baseline is retained in `paravoid-baselines/apk-2`. Payload 3 adds native sign-in and Overview. APK 2 has no browser callback
intent filter: after signing in, switch back to Talìa to finish connecting. The
normal build retains the callback for development.

For a new shell generation, export and review a complete shell baseline:

```sh
./gradlew :app:exportParavoidAndroidReleaseParavoidCompleteBaseline
```

Retain the accepted contract under `paravoid-baselines/apk-N` and point the default
`baselineDirectory` (or `-PparavoidBaselineDirectory`) at it. New manifest
capabilities, trust or shell runtime changes require a new shell generation.

### Versioning

The app version is `major.minor.<commit count>`. Major and minor are set by hand
(`taliaVersionMajor`, `taliaVersionMinor` in `gradle.properties`); the commit count
of `HEAD` (`git rev-list --count`, full history required) supplies the rest, so
nothing needs bumping before a release:

- Settings shows the app version (`BuildConfig.APP_VERSION`); the normal flavor
  uses it as `versionName`.
- `versionCode` and the default `payloadVersion` are the commit count, so both
  increase with every release (`-PparavoidPayloadVersion` still overrides).
- The Paravoid shell contract pins the manifest `versionName`. Payload builds keep
  the accepted baseline's value; building a new shell (`-PparavoidNewShell=true`)
  takes the current app version. The Store therefore lists the shell version,
  while the app reports the version of its installed payload.

See `../docs/android-publishing.md` for prebuilt shell and payload uploads and
`../docs/android-app-flows.md` for the implementation plan.

## Initial validation (2026-09-27)

Normal debug and signed Paravoid release builds passed. The shared LelloStore
publisher accepted the 22,881,175-byte shell APK with `--dry-run --json` (status
`valid`); nothing was uploaded. Both packages launched on the API 36.1 emulator.
The LelloDesign drawer and Settings navigation worked, and dark appearance
survived a full restart of the signed app.

Paravoid's update controls on the directly installed local shell report
`UPDATE_SERVICE_UNAVAILABLE`. Investigation confirmed the installed APK matches
the local artifact and `ApkGrantReader` rejects it with `CREDENTIAL_UNAVAILABLE:
APK update credential missing`. With `authentication = 'apkKey'`, LelloStore
inserts the credential during authenticated acquisition; the build artifact
does not contain one. UpdateRuntime aborts at `DeliveryClient.installedApk` and
UpdateService replaces the underlying error with the generic message. This
happens before an update request reaches LelloStore.

Version 0.1.0 (1) and its embedded payload were subsequently published on
LelloStore, publication revision 2. The live Store reports matching public
head/grant keys, verified shell and payload, Paravoid distribution mode, and an
active stream. An authenticated acquisition produced a personalized APK with
the grant present; its download hash matched the Store's response.

Installing that APK over the local shell on the API 36.1 emulator removed the
service error. Controls show installed version 1, and a manual network check
successfully discovers the published payload. The UI offers version 1 even
though version 1 is already installed; choosing download returns to that same
offer. A newer-version download/apply cycle has not been validated.

Use authenticated LelloStore acquisition for update testing; a raw/admin APK
download is not a substitute. The build uses sibling Paravoid source at commit
`6770678`.

## Payload 3 release validation

Payload 3 is published and verified on LelloStore (publication revision 6),
targeting the existing APK 2 contract. The compatibility check passed against
the committed baseline. An emulator installed the authenticated Store APK 2,
discovered payload 3, downloaded it, and applied it via the restart controls.
The updated app opened the native server/sign-in screen successfully.
Interactive production authentication was not exercised in this release check.

## Minified payload 4 release

The signed VPK is 3,302,404 bytes (payload 3 was 22,436,062 bytes), an 85.3%
reduction. Release build and APK 2 contract compatibility checks passed.
A separate emulator user launched the embedded minified payload, initiated
browser sign-in, restored encrypted pending sign-in across a cold start, and
retained dark appearance after another cold start. The crash buffer was empty.
Full authenticated Overview/sign-out and a Store-delivered upgrade from payload 3
are still untested. Payload 4 is published and verified on LelloStore (publication revision 8),
replacing payload 3 on the APK 2 stream. The exact VPK, R8 mapping and source
commit provenance are archived locally under `.local/android-releases/payload-4`
at the repository root.

## Overview and Settings refresh (payload 6)

Overview uses LelloDesign workspace spacing, semantic status colors, a service
summary panel, compact service rows and expandable report panels. A completed
report run is labeled separately from the service health described by its result.
Stale samples remain visibly stale. Setup and account actions live in Settings;
Appearance uses the shared selector. Page scroll and expanded details survive
navigation, and larger text uses stacked counts and service rows.

Light/dark and 150% text-size fixture screenshots were visually reviewed.
Twelve device tests (including existing authentication/gateway regressions),
Android lint and signed minified build checks passed against the APK 3 contract.
The fixture data exists only in androidTest. Payload 6 is published and verified
on LelloStore (publication revision 12), on the active APK 3 update stream.
The signed VPK is 3,760,741 bytes, built from source commit `17f655b`.
The exact payload, R8 mapping and provenance are archived locally under
`.local/android-releases/payload-6` at the repository root.

## Reports (payload 7)

The native Reports screen provides the report catalog, paginated run history,
manual preview execution and automatically refreshed run details using shared
LelloDesign components. Runs do not send Telegram/email notifications. Admission
request IDs are encrypted and persisted before dispatch; explicit retry recovers
the same run after an ambiguous response or app restart. The selected report/run
also survives restarts. Reports requires the backend's `/native/reports` endpoint
and current administrator access. See [report behavior](../docs/reports.md).

Validation: all 16 emulator tests passed, including native/gateway regressions,
admission retry after restart, history pagination, permission revocation and
catalog/history/result rendering. Catalog and result screenshots were reviewed.
Android lint and the signed minified APK 3 compatibility build passed. Backend
regression tests passed (151 library tests, 26 service tests, one CLI test; one
pre-existing ignored service test).

Payload 7 is published and verified on LelloStore (publication revision 14),
on the active APK 3 stream for `com.lelloman.talia` / APK 0.1.2 (3).
The signed VPK is 3,782,833 bytes, SHA-256
`19b1954f1dbb0e50bb117b8dc73e43f1401d25296b73b6debf0609f7436956c9`.
Artifacts, R8 mapping and provenance are archived in
`.local/android-releases/payload-7`. The signed minified shell opened Reports
on the emulator without a crash. A Store-delivered upgrade and authenticated
production report execution remain phone acceptance checks.

Backend commit `06d59a3` is deployed to homelab. Health returned 200 and the
Reports endpoint returned 401 without a session, both internally and through
normal HTTPS routing. Both SQLite databases were backed up and passed integrity
checks before deployment; container-local copies are under
`/data/backups/reports-20260928`. No schema migration or gateway change was needed.

## Compact Reports and browsing controls (payload 8)

Catalog/history cards are replaced with compact, full-width tappable rows.
The catalog adds name search, newest/oldest/name sorting and status/schedule
filters. History adds newest/oldest sorting and status filters across the entire
server history, preserving those selections for subsequent pages. Changing a
history control starts a fresh page. Execution details remain available on tap.

Validation: 18 emulator tests passed, including catalog search/sort/filter
combinations, dropdown interaction and history cursor reset/preservation.
Eight backend report regressions passed, including filtered ascending pagination.
Compact catalog and history screenshots were reviewed; Android lint and the
signed minified APK 3 compatibility build passed.

Payload 8 is published and verified on LelloStore (publication revision 16), on
the active APK 3 stream. The VPK is 3,841,101 bytes, SHA-256
`bf7d4a03c4caf54bd9a199bba8e8929283ddfde72f5ac0d073d05610b218c3b8`.
Exact artifacts, R8 mapping and provenance are archived in
`.local/android-releases/payload-8`. Backend source `ed2145d` is deployed and
healthy. The signed shell launched on the emulator without crash output.

## Reports pull-to-refresh (payload 9)

Reports no longer repeats the title, subtitle and Refresh button below the app
bar. The selected report name lives in the app bar. Material 3 pull-to-refresh,
using the LelloDesign theme, refreshes catalog, history and run details. A custom
accessibility action also exposes refresh. The viewport remains scrollable for
short or empty lists, and signed-out setup does not issue refresh requests.
All 18 emulator tests passed, including actual downward touch gestures on all
three Reports screens. Lint and signed minified APK 3 compatibility checks passed.

Payload 9 is published and verified on LelloStore (publication revision 18),
on the active APK 3 stream. The VPK is 3,862,165 bytes, SHA-256
`ffb3935540edaa7de07e7d29fcf8db3c661fd051477e4b52b9147b87272caf07`.
Source commit: `0e98386`; artifacts, R8 mapping and provenance are archived in
`.local/android-releases/payload-9`. No backend deployment was required.

## Shared LelloDesign browsing controls (payload 10)

Reports now consumes `LelloListControls` from the sibling Compose library at
LelloDesign commit `8f66a1f`, replacing Talìa's custom `ReportChoice` dropdown.
Sort is a neutral action showing the current order. Filter opens the reusable
sheet, with draft selections committed only by Apply. Applied criteria become
removable chips. Catalog status and schedule criteria can be combined; history
continues to apply its filter on the server before pagination. Search and
pull-to-refresh remain intact.

The library's three interaction tests, unit tests and lint passed. Talìa's 18
device tests, lint and signed minified APK 3 compatibility checks passed; shared
sheet and applied-filter screenshots were reviewed.

Payload 10 is published and verified on LelloStore (publication revision 20),
on the active APK 3 stream for `com.lelloman.talia` / APK 0.1.2 (3).
The VPK is 3,946,165 bytes, SHA-256
`c1f82358b4758e6b8122f17f71ed3b33893a2860a79a9639681c2cac114303e5`.
Source commit: `e489730`; artifacts, R8 mapping and provenance are archived in
`.local/android-releases/payload-10`. No backend deployment was required.

## Report scheduling (payload 11)

Reports history now shows the configured schedule and server-owned next run.
Edit schedule opens a LelloDesign form for daily time, IANA timezone and weekdays,
or an elapsed interval. Enable/pause preserves timing; None removes it. The form
shows existing delivery destination IDs. Scheduled runs send to those destinations;
manual Run report stays an unsent preview. Pausing does not cancel admitted runs.

Schedule saves use version checks and durable request IDs. An unconfirmed save is
persisted in the encrypted session and can be checked after restart without
applying it twice. A concurrent edit requires refreshing and reviewing the current
schedule. Both Android and the web Reports page share the new backend operations;
deploy the backend/web update before installing this payload. No migration or new
shell APK is required. Android notifications remain a later slice.

Validation: 20 Android device tests, lint, web interaction checks, report API and
scheduler regressions passed. The editor was reviewed on the emulator and at a
390px web viewport. Signed minified payload 11 is compatible with APK 3.

Payload 11 is published and verified on LelloStore (publication revision 22),
for `com.lelloman.talia` / APK 0.1.2 (3). The VPK is 3,968,409 bytes, SHA-256
`642499686db0e620823952a3ac1696ff5ca323999ec4e88fc3b454f881a5d83e`.
Source commit: `67778eb`; artifacts, R8 mapping and provenance are archived in
`.local/android-releases/payload-11`. Backend/web revision `67778eb` is deployed
and healthy. Both SQLite databases were backed up and passed integrity checks
before deployment, under `/data/backups/schedules-20260929` in the container.

## Bottom navigation (payload 12)

Phones use LelloDesign's DrawerAndBottom scaffold with Overview, Reports and
Chats tabs. Settings and Automation remain accessible from the drawer. Chats
continues to show its existing placeholder. Wide layouts retain the sidebar.
Debug build, Android lint and signed minified APK 3 compatibility checks passed.

Payload 12 is published and verified on LelloStore (publication revision 24),
for `com.lelloman.talia` / APK 0.1.2 (3). The VPK is 3,968,733 bytes, SHA-256
`24a498c87aa570869283123069665b64b0f0eb4330670cf2c52db8ef4efa00d2`.
Source commit: `149eccf`; artifacts, R8 mapping and provenance are archived in
`.local/android-releases/payload-12`. No backend deployment was required.

## Store notifications shell (APK 4)

APK 0.2.0 (4) is a new shell generation adding the verified LelloStore
notification receiver, built with embedded payload 13 and Store signing pin
`5d35a11c…9350` (`LELLOSTORE_SIGNING_CERTIFICATES`). Paravoid is now pinned to
JitPack commit `170fac4b4c` instead of a sibling checkout; the accepted baseline
is `paravoid-baselines/apk-4` (contract `290b87fd…bcffa`). Payload R8 needs the
coroutines service interfaces and Android implementations kept by name, or the
app fails to start with "Module with the Main dispatcher is missing".

A clean emulator user launched the signed shell to Overview with no crash output.
The publisher dry-run reported `valid`. APK 4 is published on LelloStore
(publication revision 26). The shell is 4,535,321 bytes, SHA-256
`15ce270dde9f7d88581e83c5366a86941246af56af4fce7c643b89e3c3088105`; source
commit `342405e`. Artifacts, R8 mapping and provenance are archived in
`.local/android-releases/apk-4`. An authenticated Store upgrade from APK 3 and
notification enrollment remain phone acceptance checks.

## Shared dashboards (payload 14)

Dashboards joins Overview, Reports and Chats in the drawer and bottom navigation.
It runs the same saved dashboards as the web client through the shared
[`dashboard/compose`](../dashboard/compose/README.md) host: the bounded QuickJS
runtime (all four shell ABIs), web-equivalent delivery, grants and engine bridge,
and a LelloDesign renderer. Requests use the existing native session and remote
access route through `/native/dashboards`, `/native/clients` and `/native/engine`;
the engine must include commit `7a4512e`, otherwise the screen reports that the
server needs the dashboards update.

Validation: 21 emulator tests passed, including the fixture-driven homelab
dashboard in light and dark, the CPU range control round trip, storage meters,
the Git recheck run and grant checks. The signed minified payload is compatible
with the APK 4 contract and launches cleanly. End-to-end use against the deployed
engine remains a phone acceptance check.

Payload 14 is published on LelloStore (publication revision 28) on the APK 4
stream, replacing payload 13. The VPK is 10,678,213 bytes (the QuickJS runtime
adds about 6.5 MB), SHA-256
`ccd0db38b47fe4c5c1d38400f2576c7986317d294efbfece1dce90fafbbd2950`.
Source commit: `d2fcce7`; artifacts, R8 mapping and provenance are archived in
`.local/android-releases/payload-14`.

## Chats and report investigation (payload 15)

The Chats tab replaces its placeholder with server-owned chat sessions
(`/native/chats`, administrators only): live tool steps, Stop, Rename and Delete,
per-session drafts and retry-safe sends. Report run details offer **Investigate**,
which opens a new chat with the run attached. The engine must include the chat
backend (LLPR/TALIA-87); older servers show "This server needs the chat update."

Validation: 24 emulator tests passed, including the chat and investigation flows
against a fixture server. The signed minified payload is compatible with the APK 4
contract. Payload 15 is published on LelloStore (publication revision 30), replacing
payload 14. The VPK is 10,805,089 bytes, SHA-256
`ad0f2409ee8912d3bdcf01eb53a56994fd9c0902c23002c8ca20be8a001555d3`. Source commit:
`ba90b13`; artifacts, R8 mapping and provenance are archived in
`.local/android-releases/payload-15`.

## Automatic updates (APK 5)

APK 0.3.0 (5) is a new shell generation built against Paravoid `1fee1e8b01`. It
checks and downloads updates on schedule, stages them with a restart prompt, and
accepts LelloStore's local update trigger (`com.lelloman.store`, pinned to its
release certificate), so the Store app can wake Talìa when releases change. The
accepted baseline is `paravoid-baselines/apk-5` (contract `78ad1bb3…6b9f`),
embedding payload 16.

Validation: all 24 emulator tests passed; the signed minified shell launched to
Overview in a clean profile, started its update service, and exposed the exported
trigger service. The publisher dry-run reported `valid`. APK 5 is published on
LelloStore (publication revision 32), replacing APK 4. The shell is 11,351,065
bytes, SHA-256 `1740bf2d2f3ab52e4f4a1be90cf56af53219b73644d6c331825936eacd2af93f`;
source commit `b1979c7`. Artifacts and provenance are archived in
`.local/android-releases/apk-5`. A Store-triggered update on a phone remains an
acceptance check.

## Paravoid 32461c8336 (APK 6)

APK 0.3.1 (6) carries Paravoid `32461c8336`, which recovers exhausted update
contention on fresh local hints. The change is in the installed update engine, so
it is a new shell generation (baseline `paravoid-baselines/apk-6`, contract
`bcbab3f2…4301`, payload 17); update behavior is otherwise unchanged from APK 5.
All 24 emulator tests passed and the signed minified shell launched cleanly in a
fresh profile with its update and trigger services. Published on LelloStore
(publication revision 34), replacing APK 5. Shell SHA-256
`fa419aeb0a461f94ff2657b3cac4235bd9da05916cedfc0a850da49a4823d454`; source commit
`8254925`; artifacts archived in `.local/android-releases/apk-6`.

## Chat screens and versioning (payload 155)

Payload 155 (app version 0.3.155) is the first release with commit-count versioning.
Chats uses a New chat floating action button, and an open conversation is a
full-screen destination outside the navigation scaffold. All 24 emulator tests
passed; the payload is compatible with the APK 6 contract. Published on LelloStore
(publication revision 36), replacing payload 17. The VPK is 10,827,521 bytes, SHA-256
`18bc9155bcaaec1e167d3c5ce2d125442b0996a4dae6257f7d8a29f45f5198f4`; source commit
`21ece6e`; artifacts archived in `.local/android-releases/payload-155`.

## Dashboard chart compatibility (payload 174)

Payload 174 (app version 0.3.174, source `4018a8e`) updates the renderer for the
delivered CPU/network chart properties. Payload 160 rejected `primaryLabel` and
could not open those dashboards. The updated renderer also handles absent optional
chart series without a null-pointer crash.

The dashboard regression passed on the physical Android 16 phone, including light
and dark rendering and the Git recheck action. The signed minified payload passed
APK 6 contract validation, was published through LelloStore, and the updated phone
rendered a live host dashboard. Build dependency: LelloDesign Compose 0.3.0 source
`3fc683b` (selected with `LELLODESIGN_COMPOSE_DIRECTORY`). Artifacts and provenance
are archived in `.local/android-releases/payload-174`.

## Native alerts

The drawer's Alerts screen lists active alerts, optionally includes resolved
alerts, and shows acknowledgement status. Administrators can acknowledge the
selected occurrence to stop its configured reminders. The server checks the
occurrence and revision; stale or disconnected actions never claim success.
The screen refreshes while visible and offers explicit Refresh after errors.
This requires the matching `/native/alerts` backend; older servers display an
update-required message. Native alerts uses the same account permissions as web
alerts, without storing an operator credential on the phone.

## Paravoid 90e0a77ffd (APK 7)

The shell carries Paravoid `90e0a77ffd`. Its built-in WebSocket push used to reject any
repeated response header. Behind the two reverse proxies in front of `store.lelloman.com`,
`Server` and `Alt-Svc` arrive twice, so instant update hints never worked off the home LAN.
The new runtime fixes this, logs push failures and resets the reconnect backoff. The range
also brings fixes for embedded-bootstrap recovery and killed first-run trials, plus Paravoid's
default full-screen restart page and Italian shell strings. No optional Paravoid feature is
enabled: there is no `restartTheme`, recovery actions or `setBusy`.

Runtime and pinned-resource changes need a new shell generation. The new baseline is
`paravoid-baselines/apk-7`, with contract `87aad648…3084` and shell `versionName` 0.3.199.
`versionCode` and the embedded payload are the release commit count. Release builds need
`LELLOSTORE_SIGNING_CERTIFICATES` set to the Store pin, as in APK 6.

## Paravoid 8e29d356e0 (APK 8)

The shell carries Paravoid `8e29d356e0`. Its update screen gains a Previous versions card that
relaunches a retained older payload after a confirmation, through the normal coordinated restart
and startup trial, and holds automatic updates until a strictly newer version arrives or the user
resumes them. Crash recovery links to the list. The selection journal moves to version 4: a shell
downgraded to an older runtime cannot read a journal this runtime rewrote. No optional Paravoid
feature is enabled.

Runtime changes need a new shell generation. The new baseline is `paravoid-baselines/apk-8`,
with contract `3cf40ec0…b0ea` and shell `versionName` 0.3.201. `versionCode` and the embedded
payload are the release commit count. Release builds need `LELLOSTORE_SIGNING_CERTIFICATES` set
to the Store pin, as in APK 7.

## UnifiedPush notifications (APK 9)

LelloStore replaced its custom push API and Binder SDK with a UnifiedPush distributor,
so `com.lelloman.store:notification-client` no longer exists and the app stopped building.
Notifications now use the official UnifiedPush connector 3.3.5 with the engine's VAPID
key; see [native notifications](../docs/store-notifications.md). `LELLOSTORE_SIGNING_CERTIFICATES`
is no longer used: the connector does not pin the distributor.

The connector adds a receiver, an exported service and an Activity to the manifest, and
`TaliaPushService` replaces `TaliaNotificationReceiver`. That changes the installed shell
contract: this needs a new shell generation (APK 9) built with `-PparavoidNewShell=true`,
whose baseline is `paravoid-baselines/apk-9` (contract `51dac160…e024`, shell
`versionName` 0.3.243) and is now the default `baselineDirectory`. Payloads for APK 8
shells cannot be built from this revision onward.
LelloDesign Compose moved from a sibling 0.3.0 checkout to the published 0.5.0 at the same time.

## LelloDesign Compose 0.8.0

The app and `dashboard/compose` use the published LelloDesign Compose 0.8.0; both Gradle files
name the version and must move together. The palette stays `blue` and the Talìa mark is unchanged.

- The serif face appears only in the product name, page titles and dialog titles. Everything else
  uses the `title*`, `body*` and `label*` styles; do not use `headline*` for figures or sections.
- Statuses are `LelloStatus`: a colored dot and a word. Cards, lists, tables, states, loaders and
  the appearance selector come from the library. Dialogs are `LelloDialog` or
  `LelloConfirmDialog`. `AppPieces.kt` holds what the library leaves to the app: the non-clickable
  row panel, the lazy-list panel edge and the waiting-state icon.
- Sign out in Settings asks first. A confirmed sign-out waits for a background refresh to finish.
- From 760 dp wide the sidebar shows, reports and chats become table rows, and New chat and Run report
  sit in the page header. Phones use a two-line list, a round New chat button and an inline Run report.
- An open report and an open run show Back in the header. Settings sits at the foot of the navigation.

`DesignScreenshotTest` opens the real activity on demo data and captures every screen. It runs only
when asked, with one argument that names the variant; a name ending in `dark` uses the dark theme:

```sh
adb shell am instrument -w -e design phone-light -e class com.lelloman.talia.DesignScreenshotTest \
  com.lelloman.talia.normal.test/androidx.test.runner.AndroidJUnitRunner
```

The images are written to the app's external cache, in `design/`.
