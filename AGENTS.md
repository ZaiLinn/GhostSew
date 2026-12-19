# AGENTS.md

NexAlloy is an LSPosed runtime module. The registered apps and their patch lists live in `app/src/main/java/io/github/nexalloy/AppPatchInfo.kt`. See [README.md](README.md) for supported apps and [DEVELOPMENT.md](DEVELOPMENT.md) for the full development and verification workflow.

## Quick Commands

Use the Gradle wrapper from the repository root. CI uses JDK 21, Android SDK Platform 37.0 and Build Tools 37.0.0. Java and Kotlin target JVM 17.

```sh
# Local iteration and production builds
./gradlew :app:assembleRelease

# APK-free tests and a targeted example
./gradlew :app:testDebugUnitTest -Pnexalloy.skipApkTests=true
./gradlew :app:testDebugUnitTest --tests io.github.nexalloy.HookTargetsTest -Pnexalloy.skipApkTests=true

# Full suite with local host fixtures
./gradlew :app:testDebugUnitTest
python3 tools/check_test_skips.py
python3 -m unittest discover -s tools -p 'test_*.py' -v

# Compare local base APKs with reviewed snapshots
./gradlew :app:checkFingerprintBaselines
./gradlew :app:checkFingerprintBaselines -Pnexalloy.fingerprintApps=all
./gradlew :app:checkFingerprintBaselines -Pnexalloy.fingerprintApps=youtube,music,reddit

# Fast new-APK triage, targeted old-vs-new DEX/resource diff, and on-device verification
python3 tools/triage_apk.py app/binaries/<App_Version.apks>
python3 tools/diff_apk_targets.py app/binaries/<pkg_old.apk> app/binaries/<pkg_new.apk> --class <Cls> --string <anchor> --resource <name_or_0xid>
python3 tools/verify_device.py <app_alias_or_package> --warm-restart

# Filtered reflection audit for a single host (optionally pinned to one APK filename)
./gradlew :app:testDebugUnitTest --tests io.github.nexalloy.ReflectionNameAuditTest -Pnexalloy.reflectionAuditApps=wikipedia -Pnexalloy.reflectionAuditApk=org.wikipedia_50625-r-2026-12-14.apk

# Check merged preferences after building the corresponding variant
python3 tools/check_music_preferences.py --app youtube --variant Release
python3 tools/check_music_preferences.py --app music --variant Release
```

Keep host base APKs under `app/binaries/` named `<packageName>_<versionName>.apk` (extract `base.apk` from `.apks`/`.apkm` via `tools/triage_apk.py` and remove redundant split bundles once staged). Some tests need additional fixtures. `PINTEREST_TEST_APK` and `WIKIPEDIA_TEST_APK` point to base APK files. `TWITCH_EMOTE_FIXTURES` points to a directory of captured provider responses. Report missing fixtures and skipped tests. The APK-free tier deliberately excludes APK-dependent classes.

### Build & Packaging Constraints

- The application ID is `io.github.zailinn.nexalloy`. The source namespace is `io.github.nexalloy`. SDK levels are min 27, compile 37 and target 37. Package only `arm64-v8a` and English resources.
- Use `./gradlew :app:assembleRelease` for both local iteration and final APKs. Keep R8 minification, obfuscation and resource shrinking disabled for Release. Release uses the root `signing.properties` when present. See [Building](README.md#building) for signing keys. Keep signing credentials and the local counter `build-number.properties` private.
- APK-producing Gradle runs increment the local version counter. Archive APKs directly in the repository root's `dist/` directory without variant subdirectories. Release uses `NexAlloy-v<version>.apk` and Debug uses `NexAlloy-v<version>-debug.apk`.
- Keep the five newest NexAlloy APKs across Release and Debug combined. After archiving, automatically delete older matching files by modification time, oldest first. Leave unrelated files and existing subdirectories alone.
- Use the exact APK path for installation because a wildcard can select several versions. After installing a module update, run `adb shell am force-stop <target.package>` before relaunching each target so LSPosed loads the new APK.

## Project Architecture

- **Entry point**: `app/src/main/java/io/github/nexalloy/MainHook.kt` & `PatchExecutor.kt`.
- **Registration** — Keep the lazy registry in `AppPatchInfo.kt`, the package queries in `app/src/main/AndroidManifest.xml` and the static scope in `app/src/main/resources/META-INF/xposed/scope.list` aligned. Medium is registered. Pinterest retains source and tests only.
- **Version selection** — Use `Patch.supportedVersions` for exact host version restrictions. An unknown version excludes restricted patches. Check runtime selection, dependencies and `activity/SettingsSchema.kt` together. Reddit uses `redditPatchesForVersion` to select its core or modern set.
- **Two-version sliding window** — Keep at most two active host versions per app (current + one previous transition release) in both `Patch.supportedVersions` and `testing/fingerprint-baselines/<app>/`. Retire older version branches and snapshots when adding a third release. Guarded by `AppRegistryConsistencyTest` along with manifest `<queries>`, `scope.list`, code stamps and reflection audit coverage.
- **Morphe-based apps** (`YouTube`, `YouTube Music`, `Reddit`): `app/src/main/java/io/github/nexalloy/morphe/` + vendored extension sources in `morphe-patches/extensions/` and resources in `morphe-patches/patches/src/main/resources/`.
- **Other apps** (`Twitch`, `Instagram`, `Facebook`, `Threads`, `X`, `Gmail`, etc.): `app/src/main/java/io/github/nexalloy/revanced/<app>/` with mirrored tests in `app/src/test/java/io/github/nexalloy/revanced/<app>/`.
- **Module Settings UI (Compose)**: `app/src/main/java/io/github/nexalloy/activity/SettingsSchema.kt`, `SettingsActivity.kt`, and `AppPatchSettingsActivity.kt`. Supports `PatchToggle` (Boolean), `ChoiceSetting` (String single-choice), and `TextSetting` (String text input) persisted via LSPosed `XSharedPreferences` (`PatchExecutor.isPatchEnabled` / `PatchExecutor.getPatchString`). Module & Info intentionally omits remote update checking and displays version, Morphe link, and open-source licenses only.
- **Last-load diagnostics**: `PatchExecutor` asynchronously reports a sanitized per-host summary (`common/PatchDiagnostics.kt`) to `activity/DiagnosticsProvider.kt` (verified via Binder `callingPackage in configurationsByPackage`). `AppPatchSettingsActivity` renders a collapsible diagnostics card with copy/clear actions at the top of each host's settings page.

## Git Workflow

- **Commit after every logical change**: keep commits small, focused, and atomic—stage and commit each completed fix or feature before moving on to the next one.

## Patch & Fingerprint Discipline

1. **Keep patch display names stable**: patch `name` strings double as `SharedPreferences` keys.
2. **Preserve finder identities** — Direct finder keys include the declaring JVM class and property name. Renaming a `FingerprintsKt` holder or moving a property changes its key.
3. **Prefer DexKit fingerprints and structural lookups over hardcoded names/IDs**: declare fingerprints in `Fingerprints.kt` (`Fingerprint` / `findMethodDirect` / `findMethodListDirect`) so patches survive host app R8 renames and benefit from NexAlloy's fingerprint cache. Resolve host resource IDs by name (`resources.getIdentifier`, checking Redex split types such as `drawable.3` on Facebook) and prefer unique structural method/field signatures with explicit fallbacks over raw `0x7f...` constants or per-version name branches.
4. **Verify Morphe resources on every extension change**: every `str("morphe_...")`, `getStringArray("morphe_...")`, and `ResourceType.DRAWABLE` reference in active Morphe extensions must exist in default `values` / `drawable*` resources. Guarded by `MorpheStringResourcesTest`.
5. **Fast host upgrade loop**:
   - Stage and triage the new APK/bundle with `python3 tools/triage_apk.py <path>` to get a single failure report (version gates, baselines + slowest queries, filtered `ReflectionNameAuditTest`, and app unit tests).
   - Trace any broken class, R8 relocation, string anchor, or resource ID drift against the previous local base APK with `python3 tools/diff_apk_targets.py <old.apk> <new.apk> --class/--string/--resource` instead of full DEX dumps.
   - Keep `AppRegistryConsistencyTest`, `PatchVersionTest`, and `checkFingerprintBaselines` green, retiring any third older version per the 2-version sliding window.
   - Commit final edits first, build `:app:assembleRelease` once, verify APK signature, and run `python3 tools/verify_device.py <app> --warm-restart` when a device is attached.
6. **Wikipedia 50625 notes**:
   - `HighResolutionImages` upgrades `200px`–`1919px` Wikimedia thumbnails to the standard `1920px` step via `coil3.network.NetworkFetcher.<init>` (native views/gallery) and `OkHttpWebViewClient.request` (inline article WebView), each guarded in its own `runCatching` block.
7. **Twitch 32.2.0 notes**:
   - `TwitchHermesSupport` patches `index.android.bundle` at process startup using offsets in `TwitchHermesEdits.kt` (regenerated via `tools/generate_twitch_hermes_edits.py`).
   - Incoming IRC frames (`PRIVMSG`, `CLEARMSG`, `CLEARCHAT`, `ROOMSTATE`) are hooked via the `twitchWebSocketTextMessage` DexKit fingerprint.
   - Keep the third-party picker coordinated with the native chat tray. Exact typed matches render inline without appending a space. The chat animation limit applies only to message rows.
   - Use `app/binaries/tv.twitch.android.app_32.2.0.apk` for DEX and fingerprint verification. Recheck the Hermes bundle identity and original bytes before changing offsets.

### Investigating a reported regression

1. **Start where the user saw the problem.** Record the host and module versions, menu path, current value and reproduction steps. Distinguish NexAlloy module toggles from Morphe settings inside the host. If the user identifies a setting, test that hypothesis first. Treat simultaneous symptoms separately until evidence links them. A PoToken toast alone does not explain a silent audio track.
2. **Collect evidence before changing state.** For silent playback, correlate the host PID, media session, active AudioTrack, output route and stream mute state using `adb shell dumpsys media_session` and `adb shell dumpsys audio`. A playing session with `mutedState:clientVolume` points to app-side volume. Check Player settings and the final volume write. A fade-in log reaching 1.0 only describes that stage of the pipeline.
3. **Isolate one variable.** Prefer the host UI so preference listeners run. Keep the track, route and system volume fixed. Compare the original state, one changed setting and the restored state. Restart the host for startup-only settings. Warn before a test may restore sound. Avoid unrelated changes to playback, queues or preferences.
4. **Leave the device in a known state.** Restore temporary changes and verify them by reading back the setting. If ADB disconnects, report the last confirmed state and any outstanding changes. Keep visitor IDs, tokens, private settings and account details out of logs shared with the user.
5. **Separate mitigation from recovery.** For missing PoTokens, record the failing stage and sanitized error category. Test that retries are bounded, cached successes remain usable, a later request can recover and unrelated exceptions remain visible. Suppressing the toast or adding a delay establishes only a mitigation.

### Instagram and Facebook version upgrades

**Establish what changed**

- Verify the package, version name and code in the supplied base APK. Keep each version under `app/binaries/` and inspect splits if a target is missing. Test the previous and new APKs independently. Keep Instagram and Facebook evidence separate even when features share a name.
- Inventory every registered patch, including disabled defaults, dependencies and shared readers under `revanced/meta/`. Compare settings keys, defaults and version gates on both releases and an unknown version. Extending `supportedVersions` only makes a patch selectable.
- Trace each changed target from its caller to the value consumed by the host. Check receiver, argument order, return and field types, null behavior, model keys and resource names. Prefer stable strings and signatures. Isolate unavoidable version-specific bindings and test them against each APK. Facebook 588's download icon ID selected a close icon on 591.

**Test beyond fingerprint matches**

- Exercise the production reflection checks and field reads with representative objects. Instagram 459 replaced 457's typed `Media.A3C()` with `Bu7(int): Object` keyed by the hash of `image_versions2`. A leftover zero-argument check broke both full-resolution photos and Story downloads. Test every consumer of a changed binding, including missing values and the original host fallback.
- Test interacting toggles separately and together. Count registrations on each actual method. On Instagram 459 two filters each registered 36 outer callbacks, exceeding the observed LSPosed limit of 64. Use one outer scope per filter with distinct inner methods. Verify local seen-state recording still runs when history upload is blocked.
- Check the action behind each menu item. On Facebook, Reels and Story use different listener slots, attachment lists require `getTreeList`, and the player manager exposes the current player indirectly. Verify the selected media, click handler, duplicate prevention and preservation of existing host actions.
- Audit ads by surface and by path, including cached feeds, direct insertions, paginated results and asynchronous requests. Follow changed match counts into callers. Facebook 591 moved a video ad request into a worker and inlined a second Story parser. Preserve shared metadata builders, completion callbacks and Future return contracts. Test that ordinary content survives. Record unverified placements separately.

**Check startup cost and report evidence**

- Compare per-query timings in `scanFingerprintBaselines.json` on the same APKs before and after changes. Narrow searches to classes identified by strings and batch related lookups. Verify descriptor sets and counts before accepting a speedup. Offline query totals exclude parts of startup and cannot establish device launch time.
- Run the relevant Instagram, shared Meta or Facebook tests, `PatchVersionTest` and the per-app baseline check. With a device, inspect LSPosed and host logs by process after a fresh scan and a cached restart, then exercise the affected features. Group repeated toasts by patch and stack trace. Without a device, report which checks passed offline and leave hook installation, visible behavior and startup latency explicitly unverified.

### YouTube and YouTube Music Regression Checks

**Hook semantics**

- Trace each changed setting from the visible label through its stored key, default, availability, reader, hook and final host behavior. Check the sibling host for the same assumption, but verify each APK independently. Compare the original patch's injection point with the runtime hook. DEX registers, receiver objects and zero-based hook arguments can refer to different values.
- Inspect the caller, parameter types, units, null branch and downstream consumer. In Music 9.46.51, zeroing `args[2]` muted playback. In YouTube 21.45.82 and 21.49.128, applying `zeroOf` to the configuration object at `args[1]` had no effect. All three versions return unnormalized volume when track metadata at `args[0]` is null. Recheck this branch on upgrades. If the signature or behavior is unknown, preserve host behavior and report the unsupported path.
- Test enabled and disabled states, including mute, partial and full volume, track changes and Music crossfades. `MusicNormalizationTest` and `YouTubeNormalizationTest` check argument preservation. Confirm actual playback separately.

**Settings ownership and ordering**

- The merged resource build keeps the first definition of a name. Give differing labels and arrays host-specific resource names while preserving stored preference keys. Check titles, summaries, export notifications and label/value order in both hosts. Test fresh defaults, retained values and removed values after upgrade. Music Start page offers Default, Home and Library. Preserve YouTube's own choices.
- The executor runs a dependency once, potentially before its registry position. YouTube's `PreferenceScreen.close()` snapshots the screens. Keep it in `finalizeYouTubeSettings` at the end of `YouTubePatches`. Check a late setting with an early dependent enabled and disabled. `YouTubeSettingsTest` checks registry order only.
- Register a shared control once through its common dependency. Test each parent alone and both together. Preserve deliberate sharing such as the SponsorBlock and DeArrow private user ID. For apparently unused settings, check dynamic lookup, custom preferences and version gates before removing an entry.
- Search all writers of a feature flag before registering an override. Check whether their version ranges overlap. Related-video flags 45614162 and 45661108 need both the filter and action-bar rules. Test neither, either and both enabled, both registration orders and both original flag values. Preserve deliberate precedence for other flags.

**Audit and release evidence**

- Run the preference checks above for both hosts after the relevant resource generation finishes. The script scans literal declarations and generated XML. Inspect helper-created entries, dynamic speed and caption lists, and packaged resources separately. Verify that a selection survives restart and changes behavior.
- Compare expected queries with the actual scan by package and version. Same-package tests can hide application classes in a separate JAR. Include direct queries outside `Fingerprints.kt` and packages without that file. Investigate missing checks before updating snapshots. Keep tests beside their logical targets and fix discovery gaps in the scanner.
- Finish source edits before final verification. If inputs change during a build, rerun the affected compile, test and packaging tasks together. Check the exact archived APK and its signature. Associate results with the artifact built from the final source.
- Report the hosts and versions covered, tests run, matched queries, skips by reason, remaining risks and device checks separately. Distinguish code inspection, DEX discovery, reflection, hook execution and user-visible behavior. When a device is unavailable, state which outcomes remain unverified.

### Shared Hook Resolution and Cache Regression Checks

In 2.1.125, restricting method lookup to the class named in the DEX reference broke multiple YouTube patches through a shared dependency. YouTube's `RecyclerView.setPadding` and YouTube Music's `FrameLayout.findViewById` both resolve to methods declared on `View`. Fingerprint baselines stayed green because discovery succeeded before reflection failed.

- Preserve superclass lookup for methods and fields in `HookTargets.kt`. Check the nearest declaration against the exact parameter and return or field types. Reject private ancestor members. Resolve constructors only on the referenced class.
- Use `Fingerprint.persistentKey` for on-demand queries. Only singleton queries can rely on class name alone. Include every variable input in `ParameterizedFingerprintKey.cacheArgument` or bypass persistent caching. Reddit's `getOver18`, `getSearchIncludeOver18` and two settings queries previously shared one cache entry.
- When changing shared resolution or caching, run `HookTargetsTest`, `FingerprintCacheKeyTest` and `RedditNewFingerprintsTest` alongside `:app:checkFingerprintBaselines`. Exercise DEX-to-reflection lookup on fresh and cached descriptors, including inherited methods and invalid signatures. Verify parameterized queries still resolve correctly when read in reverse order.
- For device verification, check both LSPosed module logs and the host process's `morphe` logcat output on cold and warm starts. Report any unverified runtime behavior separately from APK test results.

### Fingerprint Baselines

- Review `app/build/reports/fingerprints/baselines.txt` and `scanFingerprintBaselines.json` in the same directory. The default scan covers supported APKs available locally. Request specific apps to detect missing inputs. Use `twitter` for X and `music` for YouTube Music.
- Check changed descriptors, match counts, missing checks, skip reasons and same-version APK hashes before recording an intentional change. For example, `./gradlew :app:updateFingerprintBaselines -Pnexalloy.fingerprintApps=twitter` rewrites every local X version. Review modified and new JSON files under `testing/fingerprint-baselines/` before committing.
- Test all Python tools without APKs using `python3 -m unittest discover -s tools -p 'test_*.py' -v`. When changing persisted query identities, bump `FINGERPRINT_CACHE_SCHEMA` in `morphe/FingerprintCacheKey.kt`. Keep shared resolver inputs in the code stamp calculation in `app/build.gradle.kts`.

## On-Device Debugging (ADB + Root/LSPosed)

- **LSPosed module logs**: `/data/adb/lspd/log/modules_*.log` (via `adb shell su -c "tail -n 50 ..."`).
- **Avoid small logcat buffer eviction**: enlarge ring buffer with `adb logcat -G 16M` when capturing startup or toast errors (`morphe:` / `NexAlloy` / `AndroidRuntime`).
- **UI hierarchy inspection**: `adb shell uiautomator dump /sdcard/ui.xml` is useful for inspecting React Native / Compose views (e.g. Twitch's `feed-tabs-following`).
