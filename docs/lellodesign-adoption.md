# LelloDesign adoption

The web host uses the published `@lelloman/lellodesign-vue` **0.7.1** components.
The archive is vendored, so neither a sibling checkout nor registry credentials
are needed to build Talìa; see
[provenance and upgrade instructions](../dashboard/vendor/README.md).
Vue 3.5.13 and the archive are locked by `dashboard/web/package-lock.json`.

The product uses the Blue light/dark palettes and these library components:

| Responsibility | Component |
| --- | --- |
| Theme, fonts and the `lv-*` control classes | LelloTheme |
| Desktop sidebar/rail, mobile drawer, page header | LelloScaffold |
| Account identity at the navigation foot | LelloAccount, LelloDialog |
| Sign-out beside the account, with confirmation | LelloSignOutButton |
| Connection dot and accessible state label | LelloConnectionStatus |
| Light, Dark and System appearance; CPU history range | LelloSegmentedControl |
| Page sections around retained nodes | LelloSection |
| Empty states and the chat introduction | LelloState |
| Work in progress | LelloLoader |
| New chat and other actions | LelloButton, LelloFab (phone) |
| Report list on phones, run status | LelloList, LelloBadge |

Markup retained outside Vue uses the matching library classes (`lv-field`,
`lv-input`, `lv-check`, `lv-button`, `lv-list`, `lv-table`, `lv-alert`).
`dashboard/web/style.css` holds only Talìa's layout and the dashboard canvas, and
takes every color, radius and text size from tokens.

## Look

Noto Serif Display Bold is used for the product name, page titles and dialog
titles; everything else is Inter, and JetBrains Mono is for code in chat answers.
Route titles appear in the header and are not repeated in content. The header
holds the page's primary action, if it has one, and the connection dot. Status is
a dot and a word. Solid red appears only in the confirmation of a deletion. The
Talìa logo is the product mark and stays distinct from the account avatar.

Dashboard, Alerts, Users and Reports fill the workspace. Settings and Sharing are
640 px task groups with fields up to 480 px; prose is limited to 72ch. The sidebar
is 232 px expanded or 80 px collapsed, and below 760 CSS pixels it is a drawer.

## Navigation and appearance

Navigation exposes Dashboard, Chats, Settings, permitted Alerts, and the
admin-only pages. It is separate from the screens and navigation authored inside a
saved dashboard. Account identity is never placed in the header.

Appearance is the first section in Settings. It and the sidebar state persist in
the browser; System follows the OS. The connection dot reports the engine
transport, or account catalog connectivity before a dashboard is loaded. Its
label appears on hover, keyboard focus or tap.

## Retained runtime

Host navigation, resizing, sidebar collapse and theme changes retain the dashboard
DOM island, its Worker, ViewModel and subscriptions. Reload and Restart keep their
explicit semantics. The dirty-edit guard is checked again immediately before a
runtime is replaced, so edits made while a switch is loading are preserved.
Sharing drafts are retained per dashboard during navigation and catalog polling;
the original access revision stays attached, so external changes produce a save
conflict. Server permissions remain authoritative.

## Authored dashboards

`renderer.js` draws the dashboard language with the same tokens: cards, buttons,
tables, charts and status. The declarative `SegmentedControl` node mounts the
library component and maps selection to the existing ViewModel actions. Removed
controls are unmounted, and distinct radio names isolate multiple controls. Chart
series use the primary and warning colors, as on Android.

## Sign-in page

`deploy/login.html` is compiled into the server. It links the bundled
`dist/chrome.css` and follows the saved appearance. LelloAuth owns the
authentication screens themselves.

## Verification

`dashboard/tests/access.mjs` exercises the real server and OIDC boundary. It
checks the shell, runtime identity retention, sharing drafts, keyboard appearance
selection, theme persistence, reduced motion, the mobile drawer, narrow overflow,
1920 px layouts, and the three fonts, their MIME type and licences through the
production asset packager. The host, chat, report, monitoring and renderer
suites in `dashboard/tests` cover the remaining screens.
