# LelloDesign dependency

Talìa vendors the published package `@lelloman/lellodesign-vue` **0.8.0**
(LelloDesign tag `vue-v0.8.0`) as `lellodesign-vue-0.8.0.tgz`. The file is the
registry archive, byte for byte. Neither a sibling checkout nor registry
credentials are needed to build Talìa.

Source: https://fucina.homelab/lelloman/lellodesign

| Digest | Value |
| --- | --- |
| SHA-1 (npm `shasum`) | `e18febcb13d2c0523e9656b0bc6b868862f57106` |
| SHA-256 | `1dcff8139e54df5b53cc0c613913915a2829a99f8c2e143f689607481ee9dc65` |

To upgrade, run `npm pack @lelloman/lellodesign-vue@VERSION` on a workstation with
registry access, compare the SHA-1 with the published `shasum`, put the archive
here, point `dashboard/web/package.json` at it, run `npm install` in
`dashboard/web`, and remove the previous archive. Read the upgrade guides in
LelloDesign's `docs/upgrades` for every version crossed, then rerun the browser
checks. Never modify the package contents. Vue stays external.

`dashboard/build-web.sh` emits the package fonts (Inter, Literata SemiBold and
JetBrains Mono) into `dashboard/web/dist/fonts` with the SIL Open Font
License text of each. `deploy/package-web.py` ships that folder and the server
serves the fonts as `font/woff2`.
