# APK 7 shell baseline

Package `com.lelloman.talia`, version 0.3.199, built against Paravoid `90e0a77ffd` from JitPack.
Contract: `87aad648ef6865edada5089f0fec372a7f84b86b7fb55985639a84f8c25e3084`.

Exported with `exportParavoidAndroidReleaseParavoidCompleteBaseline` and
`-PparavoidNewShell=true`. This is a new shell generation, not a compatible update for APK 6:
it carries the updated installed Paravoid runtime, whose push handshake now tolerates repeated
proxy response headers (so instant update hints work off the home LAN), and Paravoid's new
default full-screen restart page and Italian shell strings, which change the pinned resources.
No optional Paravoid features are enabled. It keeps scheduled update checks and downloads with
a restart prompt, and trusts `com.lelloman.store` (release certificate pin) as a local update
trigger caller.
Do not regenerate this baseline from payload changes to bypass compatibility checks.
