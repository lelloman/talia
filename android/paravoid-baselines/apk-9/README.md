# APK 9 shell baseline

Package `com.lelloman.talia`, version 0.3.243, built against Paravoid `8e29d356e0` from JitPack.
Contract: `51dac16018bb552af61c070e7e27997f74c1e123f6636f87d48d87975ee4e024`.

Exported with `exportParavoidAndroidReleaseParavoidCompleteBaseline` and
`-PparavoidNewShell=true`. This is a new shell generation, not a compatible update for APK 8:
native notifications moved from LelloStore's removed Binder SDK to the official UnifiedPush
connector 3.3.5, whose receiver, exported service and Activity join the manifest, and
`TaliaPushService` replaces `TaliaNotificationReceiver`. The Paravoid runtime is unchanged
from APK 8. It keeps scheduled update checks and downloads with a restart prompt, and trusts
`com.lelloman.store` (release certificate pin) as a local update trigger caller.
Do not regenerate this baseline from payload changes to bypass compatibility checks.
