# LelloDesign dependency

Talìa vendors the published package `@lelloman/lellodesign-vue` **0.7.1**
(LelloDesign tag `vue-v0.7.1`) as `lellodesign-vue-0.7.1.tgz`. The file is the
registry archive, byte for byte. Neither a sibling checkout nor registry
credentials are needed to build Talìa.

Source: https://fucina.homelab/lelloman/lellodesign

| Digest | Value |
| --- | --- |
| SHA-1 (npm `shasum`) | `745f96b8de5a6ac042450335c275d109522aba3c` |
| SHA-256 | `6dbb19089ccdad2f8cd0c43fd3169be3b9c3a5f363fc7c35775f544c0ab5d0f5` |

To upgrade, run `npm pack @lelloman/lellodesign-vue@VERSION` on a workstation with
registry access, compare the SHA-1 with the published `shasum`, put the archive
here, point `dashboard/web/package.json` at it, run `npm install` in
`dashboard/web`, and remove the previous archive. Read the upgrade guides in
LelloDesign's `docs/upgrades` for every version crossed, then rerun the browser
checks. Never modify the package contents. Vue stays external.

`dashboard/build-web.sh` emits the package fonts (Inter, Noto Serif Display Bold
and JetBrains Mono) into `dashboard/web/dist/fonts` with the SIL Open Font
License text of each. `deploy/package-web.py` ships that folder and the server
serves the fonts as `font/woff2`.
