# AGENTS.md

GhostSew is an LSPosed runtime module (`io.github.zailinn.ghostsew`, legacy JVM source namespace `io.github.nexalloy`). Registered hosts live in `app/src/main/java/io/github/nexalloy/AppPatchInfo.kt`. See [README.md](README.md) for features, [DEVELOPMENT.md](DEVELOPMENT.md) for the full developer guide, and [docs/UPSTREAM_SYNC.md](docs/UPSTREAM_SYNC.md) for upstream sync commit SHAs.

## Stability Maintenance

GhostSew is in stability maintenance. Prioritize reproducible bugs and defects supported by clear evidence. Preserve the existing architecture, behavior and interfaces by default. Exercise restraint when changing code that already works reliably.

Keep each fix as local as possible. Avoid changing the shared framework to solve a local bug. Avoid unrelated refactoring, speculative optimizations and unnecessary abstractions. Add a regression test for each bug fix whenever practical and verify that related functionality still works.

## On-Demand Playbooks (Read Before Touching)

Load the matching section of [docs/REGRESSION_PLAYBOOK.md](docs/REGRESSION_PLAYBOOK.md) before modifying these areas:
- **Instagram / Facebook upgrades**: `Instagram and Facebook Version Upgrades`
- **YouTube / YouTube Music hooks, flags, or preferences**: `YouTube and YouTube Music Regression Checks`
- **Shared hook resolution or fingerprint cache (`HookTargets.kt`, `FingerprintCacheKey.kt`)**: `Shared Hook Resolution and Cache Regression Checks`
- **Dynamic proxies (`Proxy.newProxyInstance`) or Compose action-bar hooks**: `Dynamic Proxy and Compose Hook Regression Checks`
- **Live user bug / audio / PoToken investigations**: `Investigating a Reported Regression`
- **Twitch 32.2.0 Hermes or Wikipedia 50625 notes**: `Host-Specific Notes`

## Parallel Work and Build Limits

- Start temporary worktrees from the current integration commit. Record the base SHA and owner. Reuse the main checkout for integration and final verification.
- Coordinate one Gradle invocation at a time across all GhostSew worktrees on the same machine. Parallelize editing and lightweight checks. Queue compilation, unit tests, DEX audits, fingerprint scans and packaging with one designated builder. Combine compatible test filters in one invocation.
- Use `./gradlew --max-workers=2` for the commands below. The worker limit applies per invocation. Under memory pressure use `--max-workers=1 --no-parallel`. Wait for active builds to finish and leave unrelated daemons running.
- Run `:app:assembleRelease` once from the integrated checkout. Keep build counters and output directories local to each checkout.
- After integration, check `git worktree list --porcelain`, ancestry, untracked files and ignored local data. Preserve unique work before removal. Remove only inactive task worktrees with `git worktree remove`, review `git worktree prune --dry-run` before pruning and verify the remaining list.

## Quick Commands

Run from the repository root (CI uses JDK 21, Android SDK 37.0, Build Tools 37.0.0; Java/Kotlin target JVM 17):

```sh
# Local iteration & final signed APK
./gradlew :app:assembleRelease

# Fast APK-free tier & Python tool unit tests
./gradlew :app:testDebugUnitTest -Pnexalloy.skipApkTests=true
python3 -m unittest discover -s tools -p 'test_*.py' -v

# Full suite & local fingerprint baselines
./gradlew :app:testDebugUnitTest
python3 tools/check_test_skips.py
./gradlew :app:checkFingerprintBaselines -Pnexalloy.fingerprintApps=all

# Start here for a new host version. Replace the quoted path with the supplied file.
python3 tools/triage_apk.py "app/binaries/App_Version.apk"

# Run only as needed for a reported change, a targeted rerun, or device verification
python3 tools/diff_apk_targets.py app/binaries/<pkg_old.apk> app/binaries/<pkg_new.apk> --class <Cls> --string <anchor> --resource <name_or_0xid>
./gradlew --max-workers=2 :app:testDebugUnitTest --tests io.github.nexalloy.ReflectionNameAuditTest -Pnexalloy.reflectionAuditApps=<alias>
./gradlew --max-workers=2 :app:checkFingerprintBaselines -Pnexalloy.fingerprintApps=<alias>
python3 tools/verify_device.py <app_alias_or_package> --warm-restart
python3 tools/run_device_smoke.py  # Debug settings and diagnostics instrumentation on one device

# Verify merged YouTube / Music preferences after Release resource generation
python3 tools/check_music_preferences.py --app youtube --variant Release
python3 tools/check_music_preferences.py --app music --variant Release
```

## Build, Packaging & Fixture Constraints

- **SDK & Packaging**: minSdk 27, compileSdk 37, targetSdk 37; `arm64-v8a` and English resources only.
- **Release builds**: Use `:app:assembleRelease` for both local iteration and final APKs. Keep R8 minification, obfuscation, and resource shrinking **disabled** (`isMinifyEnabled = false`, `isShrinkResources = false`). Keep `signing.properties` and `build-number.properties` private.
- **APK archiving**: Each APK-producing run increments the build counter, writes directly to `dist/GhostSew-v<version>.apk` (or `-debug.apk`), and keeps only the 5 newest GhostSew APKs across variants (oldest pruned automatically).
- **Host fixtures (`app/binaries/`)**: This directory holds the base APK of **every registered host** (one per supported version, within the 2-version window), named `<packageName>_<versionName>.apk` (extract `base.apk` from `.apks`/`.apkm` via `tools/triage_apk.py` and delete redundant split bundles once staged). Tests and tools resolve host APKs from here by default; environment variables (`GMAIL_TEST_APK`, `MEDIUM_TEST_APK`, `TWITCH_EMOTE_FIXTURES`) only override the location. A host whose APK is missing here makes its tests skip, which fails `python3 tools/check_test_skips.py` — stage the APK instead of relaxing the check.
- **Twitch emote fixtures (`testing/twitch-emotes/`)**: Captured 7TV / BTTV / FFZ response bodies (`<global endpoint domain>-<global|roomId>`) that `TwitchEmotesTest` parses with the production catalog; `TWITCH_EMOTE_FIXTURES` only overrides the directory. Refresh by re-downloading the endpoints listed in that folder's README.
- **On-device install**: Always install an exact APK path (never wildcards), then run `adb shell am force-stop <target.package>` before relaunching so LSPosed loads the new APK.

## Architecture & Guardrails

- **Entry point**: `MainHook.kt` & `PatchExecutor.kt`.
- **Host layout**:
  - Morphe-based (`YouTube`, `YouTube Music`, `Reddit`): `app/src/main/java/io/github/nexalloy/morphe/` + vendored `morphe-patches/extensions/` & `morphe-patches/patches/src/main/resources/`. Any extension resource change (`str("morphe_...")`, arrays, drawables) must exist in default resources — guarded by `MorpheStringResourcesTest` and `tools/check_music_preferences.py`.
  - Other hosts: `app/src/main/java/io/github/nexalloy/revanced/<app>/` with mirrored tests under `app/src/test/...`.
- **Registry alignment & 2-version sliding window**: Keep `AppPatchInfo.kt`, `AndroidManifest.xml` `<queries>`, `META-INF/xposed/scope.list`, `app/build.gradle.kts` code stamps, `ReflectionNameAuditTest.hosts`, and `tools/triage_apk.py` `APP_SPECS` in sync. Match package names and aliases exactly. Set `supports_baselines=True` only for hosts in `FingerprintTestReport.targets`. Keep **at most 2 active host versions per app** (current + previous transition release) in `Patch.supportedVersions` and `testing/fingerprint-baselines/<app>/`; retire older branches/snapshots when adding a third. Run both `AppRegistryConsistencyTest` and the Python tool tests (`HostRegistryTest`) after registry edits.
- **Module Settings UI (Compose)**: `SettingsSchema.kt`, `SettingsActivity.kt`, `AppPatchSettingsActivity.kt` (`PatchToggle`, `ChoiceSetting`, `TextSetting` backed by LSPosed remote preferences: the host side reads them with `xposed.getRemotePreferences(lpparam.packageName)` in `PatchExecutor`, the module side through `AppPatchSettingsActivity`). Host-side patch settings are separate and live in the host app's own `morphe_prefs` (`SharedPrefCategory`). Module & Info intentionally omits remote update checking and shows version, Morphe link, and open-source licenses only.
- **Last-load diagnostics**: `PatchExecutor` asynchronously reports a sanitized per-host summary (`common/PatchDiagnostics.kt`) to `activity/DiagnosticsProvider.kt` (verified by Binder `callingPackage in configurationsByPackage`), shown in a collapsible card with copy/clear actions in `AppPatchSettingsActivity`.

## Patch, Fingerprint & Git Discipline

1. **Atomic commits**: Commit after every logical, verified change; keep commits small and focused.
2. **Stable keys & identities**: Never casually rename patch `name` strings (they are `SharedPreferences` keys) or move/rename `FingerprintsKt` direct finders (their JVM owner + property name is the cache key). Bump `FINGERPRINT_CACHE_SCHEMA` in `morphe/FingerprintCacheKey.kt` when persisted query identities change.
3. **Resilient bindings**: Prefer DexKit fingerprints (`Fingerprints.kt`), resource-name lookups (`resources.getIdentifier`, checking Redex split types such as `drawable.3`), and unique structural method/field signatures with explicit fallbacks over hardcoded obfuscated names or raw `0x7f...` IDs.
4. **Fingerprint baselines**: Review `app/build/reports/fingerprints/baselines.txt`, `scanFingerprintBaselines.json`, and the git diff under `testing/fingerprint-baselines/` before committing baseline updates. Use `twitter` for X and `music` for YouTube Music.
5. **Avoid hot-loop hooks**: Never hook per-sample, per-frame, or per-draw loops with reflection; hoist updates to buffer, flush, or state boundaries. When diagnosing video-only stutter with smooth audio, audit *all* hooks sharing `ExoPlayer:Playback` (including audio patches), not only video or decoder hooks.

## Upstream Sync

For every NexAlloy or Morphe port, record the upstream repository and full source commit SHA(s) in the commit body. After the port lands locally, append the source and local commit SHA(s), scope and verification to [docs/UPSTREAM_SYNC.md](docs/UPSTREAM_SYNC.md). Separate audited or deferred commits from applied changes.

## Routine Host Upgrades

1. Keep the previous base APK for comparison. From the repository root, run the triage command in Quick Commands once with the supplied `.apk`, `.apks`, `.apkm` or `.xapk` path. The script stages the base APK in `app/binaries/`, checks version gates and runs the applicable fingerprint checks, cross-version method drift analysis, reflection audit and host tests. Skip Google Photos verification.
2. Read the checklist and confirm the new package and version were actually tested. If the applicable checks passed and there are no new risks, report the offline result and stop. Unchanged review items alone do not require rerunning Gradle or testing on a device.
3. For failures or new risks, inspect `app/build/reports/reflection/audit.txt` and `app/build/reports/fingerprints/baselines.txt` before rerunning checks. Use `tools/diff_apk_targets.py` with the old and new APKs and only the relevant class, string or resource selectors. Check existing host tests and distinguish a missing version baseline from a broken hook.
4. Fix confirmed regressions, review any version gate or baseline changes and rerun the affected checks using the host alias in Quick Commands. Follow the release steps below for production changes. Use device verification only for affected behavior that remains uncertain offline.

### Reviewing method drift

- Resolve missing fingerprints or members first. Then inspect HIGH entries in `app/build/reports/fingerprints/method-drift.txt` against both target bodies and the Hook that uses them. Weigh MEDIUM against feature importance and existing host tests. INFO usually needs no individual review.
- Missing reference data leaves risk unknown. A structural change alone cannot establish patch failure. Never automatically rewrite production Hooks or weaken rules to reach zero warnings. Without concrete evidence of a regression, routine upgrades need no extra device pass.
- Keep this offline check small. Add a targeted regression test when a real false positive or missed regression warrants it. See [the upgrade guide](DEVELOPMENT.md#method-drift-during-upgrades).

## Reflection Audit Maintenance

- Use the reflection audit to catch broken hooks during host upgrades and reduce manual investigation and device testing.
- Compare the new results with the previous version. Investigate missing targets, signature mismatches, failed queries and newly unresolved calls first. Check existing host-specific tests before scheduling device checks for affected features.
- Treat the remaining review list as known coverage gaps. There is no target count. Leave the scanner as-is during routine upgrades unless a concrete missed hook or false alarm warrants a fix. Reproduce it in a focused regression test before changing the scanner. Keep unknown candidates visible.
- Use `app/build/reports/reflection/audit.txt` for the latest run and [the reflection audit review](docs/REFLECTION_AUDIT_REVIEW.md) for historical context. Report offline checks separately from on-device behavior.

## Verification, Debugging & Reporting

- **Fast upgrade loop**: `triage_apk.py` → `diff_apk_targets.py` for broken targets → update patches/tests/baselines → commit final edits → build `:app:assembleRelease` once → verify signature with `apksigner verify` → optionally run `verify_device.py <app> --warm-restart`.
- **On-device debugging**: LSPosed logs live at `/data/adb/lspd/log/modules_*.log` (via `adb shell su -c "tail -n 50 ..."`). Use `adb logcat -G 16M` to avoid ring-buffer eviction, and `adb shell uiautomator dump /sdcard/ui.xml` for Compose/React Native UI trees.
- **Honest reporting**: Always report hosts/versions covered, tests executed, skipped tests with reasons, and sanitized logs only (never leak tokens, cookies, UUIDs, or account details). Explicitly distinguish offline verification (code/DEX/reflection/tests) from unverified on-device runtime behavior.
