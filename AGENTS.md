# AGENTS.md

NexAlloy is an LSPosed runtime module. The registered apps and their patch lists live in `app/src/main/java/io/github/nexalloy/AppPatchInfo.kt`. See [README.md](README.md) for supported apps and [DEVELOPMENT.md](DEVELOPMENT.md) for the full development and verification workflow.

## Quick Commands

Use the Gradle wrapper from the repository root. CI uses JDK 21, Android SDK Platform 37.0 and Build Tools 37.0.0. Java and Kotlin target JVM 17.

```sh
# Local iteration and production builds
./gradlew :app:assembleFastRelease
./gradlew :app:assembleRelease

# APK-free tests and a targeted example
./gradlew :app:testDebugUnitTest -Pnexalloy.skipApkTests=true
./gradlew :app:testDebugUnitTest --tests io.github.nexalloy.HookTargetsTest -Pnexalloy.skipApkTests=true

# Full suite with local host fixtures
./gradlew :app:testDebugUnitTest
python3 tools/check_test_skips.py

# Compare local base APKs with reviewed snapshots
./gradlew :app:checkFingerprintBaselines
./gradlew :app:checkFingerprintBaselines -Pnexalloy.fingerprintApps=youtube,music,reddit

# Check merged preferences after building the corresponding variant
python3 tools/check_music_preferences.py --app youtube --variant Release
python3 tools/check_music_preferences.py --app music --variant Release
```

Keep host APKs under `app/binaries/`. Some tests need additional fixtures. `PINTEREST_TEST_APK` and `WIKIPEDIA_TEST_APK` point to base APK files. `TWITCH_EMOTE_FIXTURES` points to a directory of captured provider responses. Report missing fixtures and skipped tests. The APK-free tier deliberately excludes APK-dependent classes.

### Build & Packaging Constraints

- The application ID is `io.github.zailinn.nexalloy`. The source namespace is `io.github.nexalloy`. SDK levels are min 27, compile 37 and target 37. Package only `arm64-v8a` and English resources.
- `fastRelease` inherits `release` signing from the root `signing.properties` when present. Both disable R8 and resource shrinking. See [Building](README.md#building) for signing keys. Keep signing credentials and the local counter `build-number.properties` private.
- APK-producing Gradle runs increment the local version counter. Variant assembly archives versioned APKs under `dist/Release/`, `dist/fastRelease/` and `dist/debug/`. Preserve previous builds. Use the exact APK path for installation because a wildcard can select several versions.
- Use `assembleFastRelease` for local iteration and `assembleRelease` for the final artifact. After installing a module update, run `adb shell am force-stop <target.package>` before relaunching each target so LSPosed loads the new APK.

## Project Architecture

- **Entry point**: `app/src/main/java/io/github/nexalloy/MainHook.kt` & `PatchExecutor.kt`.
- **Registration** — Keep the lazy registry in `AppPatchInfo.kt`, the package queries in `app/src/main/AndroidManifest.xml` and the static scope in `app/src/main/resources/META-INF/xposed/scope.list` aligned. Medium is registered. Pinterest retains source and tests only.
- **Version selection** — Use `Patch.supportedVersions` for exact host version restrictions. An unknown version excludes restricted patches. Check runtime selection, dependencies and `activity/SettingsSchema.kt` together. Reddit uses `redditPatchesForVersion` to select its core or modern set.
- **Morphe-based apps** (`YouTube`, `YouTube Music`, `Reddit`): `app/src/main/java/io/github/nexalloy/morphe/` + vendored extension sources in `morphe-patches/extensions/` and resources in `morphe-patches/patches/src/main/resources/`.
- **Other apps** (`Twitch`, `Instagram`, `Facebook`, `Threads`, `X`, `Gmail`, etc.): `app/src/main/java/io/github/nexalloy/revanced/<app>/` with mirrored tests in `app/src/test/java/io/github/nexalloy/revanced/<app>/`.
- **Module Settings UI (Compose)**: `app/src/main/java/io/github/nexalloy/activity/SettingsSchema.kt` and `AppPatchSettingsActivity.kt`. Supports `PatchToggle` (Boolean), `ChoiceSetting` (String single-choice), and `TextSetting` (String text input) persisted via LSPosed `XSharedPreferences` (`PatchExecutor.isPatchEnabled` / `PatchExecutor.getPatchString`).

## Git Workflow

- **Commit after every logical change**: keep commits small, focused, and atomic—stage and commit each completed fix or feature before moving on to the next one.

## Patch & Fingerprint Discipline

1. **Keep patch display names stable**: patch `name` strings double as `SharedPreferences` keys.
2. **Preserve finder identities** — Direct finder keys include the declaring JVM class and property name. Renaming a `FingerprintsKt` holder or moving a property changes its key.
3. **Prefer DexKit fingerprints over hardcoded obfuscated names**: declare fingerprints in `Fingerprints.kt` (`Fingerprint` / `findMethodDirect` / `findMethodListDirect`) so patches survive host app R8 renames and benefit from NexAlloy's fingerprint cache.
4. **Verify Morphe resources on every extension change**: every `str("morphe_...")`, `getStringArray("morphe_...")`, and `ResourceType.DRAWABLE` reference in active Morphe extensions must exist in default `values` / `drawable*` resources. Guarded by `MorpheStringResourcesTest`.
5. **Twitch 32.2.0 notes**:
   - `TwitchHermesSupport` patches `index.android.bundle` at process startup using offsets in `TwitchHermesEdits.kt` (regenerated via `tools/generate_twitch_hermes_edits.py`).
   - Incoming IRC frames (`PRIVMSG`, `CLEARMSG`, `CLEARCHAT`, `ROOMSTATE`) are hooked via the `twitchWebSocketTextMessage` DexKit fingerprint.
   - Keep the third-party picker coordinated with the native chat tray. Exact typed matches render inline without appending a space. The chat animation limit applies only to message rows.
   - Use `app/binaries/tv.twitch.android.app_32.2.0.apk` for DEX and fingerprint verification. Recheck the Hermes bundle identity and original bytes before changing offsets.

### YouTube and YouTube Music Regression Checks

- **Start with the reported setting.** Follow the user's menu path in the correct host. Trace the visible label to the stored key, default, runtime reader and hook. When testing on a device, record the original value, change one setting at a time, restart if required and restore temporary changes. Keep playback and output conditions constant. For silent playback, `PLAYING` with `mutedState:clientVolume` points to app-side volume. Check Player settings before changing unrelated options.
- **Verify argument meaning in each supported APK.** Inspect the caller, parameter types and branch that produces the final value. In Music 9.46.51, setting `args[2] = 0f` muted playback. In YouTube 21.45.82 and 21.49.128, zeroing the configuration object at `args[1]` did nothing. These versions bypass normalization with null track metadata at `args[0]`, preserving input volume. Recheck that branch on upgrades. Test the switch both ways at mute, partial and full volume, including Music crossfades.
- **Keep host resources separate.** The merged resource build keeps the first definition of a name. Give different labels or arrays distinct resource names while preserving stored preference keys. Check both hosts' generated resources with the commands above. Verify label/value order, enum compatibility and old saved values. Music Start page offers only Default, Home and Library. Preserve YouTube's own choices. Inspect dynamically populated lists separately.
- **Register settings before taking the snapshot.** Dependencies can run early and the executor runs each patch once. Keep `finalizeYouTubeSettings` last in `YouTubePatches` and `PreferenceScreen.close()` out of YouTube's `SettingsHook`. Register shared controls once through their common dependency. Check that each exposed option has a consumer and a working hook for that version. Test overlapping flag overrides individually and together in both registration orders.
- **Verify coverage before reporting success.** Compare the expected queries with the scan report, including queries outside `Fingerprints.kt` and application classes shadowed by same-package tests. Investigate missing checks before updating snapshots. Report matched, skipped and unverified behavior separately. A quieter error path or retry delay, such as the missing PoToken handling, still requires evidence of recovery before claiming the underlying failure is fixed.

### Shared Hook Resolution and Cache Regression Checks

In 2.1.125, restricting method lookup to the class named in the DEX reference broke multiple YouTube patches through a shared dependency. YouTube's `RecyclerView.setPadding` and YouTube Music's `FrameLayout.findViewById` both resolve to methods declared on `View`. Fingerprint baselines stayed green because discovery succeeded before reflection failed.

- Preserve superclass lookup for methods and fields in `HookTargets.kt`. Check the nearest declaration against the exact parameter and return or field types. Reject private ancestor members. Resolve constructors only on the referenced class.
- Use `Fingerprint.persistentKey` for on-demand queries. Only singleton queries can rely on class name alone. Include every variable input in `ParameterizedFingerprintKey.cacheArgument` or bypass persistent caching. Reddit's `getOver18`, `getSearchIncludeOver18` and two settings queries previously shared one cache entry.
- When changing shared resolution or caching, run `HookTargetsTest`, `FingerprintCacheKeyTest` and `RedditNewFingerprintsTest` alongside `:app:checkFingerprintBaselines`. Exercise DEX-to-reflection lookup on fresh and cached descriptors, including inherited methods and invalid signatures. Verify parameterized queries still resolve correctly when read in reverse order.
- For device verification, check both LSPosed module logs and the host process's `morphe` logcat output on cold and warm starts. Report any unverified runtime behavior separately from APK test results.

### Fingerprint Baselines

- Review `app/build/reports/fingerprints/baselines.txt` and `scanFingerprintBaselines.json` in the same directory. The default scan covers supported APKs available locally. Request specific apps to detect missing inputs. Use `twitter` for X and `music` for YouTube Music.
- Check changed descriptors, match counts, missing checks, skip reasons and same-version APK hashes before recording an intentional change. For example, `./gradlew :app:updateFingerprintBaselines -Pnexalloy.fingerprintApps=twitter` rewrites every local X version. Review modified and new JSON files under `testing/fingerprint-baselines/` before committing.
- Test the comparator without APKs using `python3 tools/test_fingerprint_baselines.py`. When changing persisted query identities, bump `FINGERPRINT_CACHE_SCHEMA` in `morphe/FingerprintCacheKey.kt`. Keep shared resolver inputs in the code stamp calculation in `app/build.gradle.kts`.

## On-Device Debugging (ADB + Root/LSPosed)

- **LSPosed module logs**: `/data/adb/lspd/log/modules_*.log` (via `adb shell su -c "tail -n 50 ..."`).
- **Avoid small logcat buffer eviction**: enlarge ring buffer with `adb logcat -G 16M` when capturing startup or toast errors (`morphe:` / `NexAlloy` / `AndroidRuntime`).
- **UI hierarchy inspection**: `adb shell uiautomator dump /sdcard/ui.xml` is useful for inspecting React Native / Compose views (e.g. Twitch's `feed-tabs-following`).
