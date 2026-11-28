# APK 8 shell baseline

Package `com.lelloman.talia`, version 0.3.201, built against Paravoid `8e29d356e0` from JitPack.
Contract: `3cf40ec0fe2bd14e854c30803d668751139731b6572e1167616df8d8fdadb0ea`.

Exported with `exportParavoidAndroidReleaseParavoidCompleteBaseline` and
`-PparavoidNewShell=true`. This is a new shell generation, not a compatible update for APK 7:
it carries the updated installed Paravoid runtime, whose shell update screen lists retained
previous versions and can relaunch one, holding automatic updates until a newer version arrives,
and whose selection journal moves to version 4. No optional Paravoid features are enabled. It
keeps scheduled update checks and downloads with a restart prompt, and trusts
`com.lelloman.store` (release certificate pin) as a local update trigger caller.
Do not regenerate this baseline from payload changes to bypass compatibility checks.
