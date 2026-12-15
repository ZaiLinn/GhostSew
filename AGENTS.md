# AGENTS.md

Repository guide for AI coding agents working on **NexAlloy** (an LSPosed/Xposed runtime patcher for YouTube, YouTube Music, Reddit, Twitch, Instagram, Facebook, Threads, X, Gmail, LinkedIn, Pixiv, Tumblr, IMDb, Wikipedia, Quora, and more).

## Quick Commands

```sh
# Fast local iteration APK (same release signing & applicationId, R8 disabled -> ~15s)
./gradlew assembleFastRelease

# Production release APK (R8 disabled, arm64-v8a + en only)
./gradlew assembleRelease

# APK-free unit tests (fast, no host APKs required)
./gradlew :app:testDebugUnitTest -Pnexalloy.skipApkTests=true

# Targeted unit test
./gradlew :app:testDebugUnitTest --tests io.github.nexalloy.MorpheStringResourcesTest -Pnexalloy.skipApkTests=true

# Full unit + APK fingerprint test suite (uses app/binaries/*.apk)
./gradlew :app:testDebugUnitTest
python3 tools/check_test_skips.py
```

### Build & Packaging Constraints
- `app/build.gradle.kts` packages **`arm64-v8a` only** and **English (`en`) only** (`GenerateStringsTask` only emits default `values` resources).
- Every `assemble*` build archives a versioned copy into `dist/<type>/` (`dist/Release/NexAlloy-v<versionName>.apk`, `dist/fastRelease/NexAlloy-v<versionName>-fastRelease.apk`, `dist/debug/NexAlloy-v<versionName>-debug.apk`), preserving all previous builds.
- Use `assembleFastRelease` for rapid on-device testing (`adb install -r dist/fastRelease/NexAlloy-v*-fastRelease.apk`), and `assembleRelease` for final release builds.
- After installing an updated module APK, always `adb shell am force-stop <target.package>` before launching the target app so LSPosed loads the new APK.

## Project Architecture

- **Entry point**: `app/src/main/java/io/github/nexalloy/MainHook.kt` & `PatchExecutor.kt`.
- **Registry**: `app/src/main/java/io/github/nexalloy/AppPatchInfo.kt` maps each target package to its patch array.
- **Morphe-based apps** (`YouTube`, `YouTube Music`, `Reddit`): `app/src/main/java/io/github/nexalloy/morphe/` + vendored extension sources in `morphe-patches/extensions/` and resources in `morphe-patches/patches/src/main/resources/`.
- **Other apps** (`Twitch`, `Instagram`, `Facebook`, `Threads`, `X`, `Gmail`, etc.): `app/src/main/java/io/github/nexalloy/revanced/<app>/` with mirrored tests in `app/src/test/java/io/github/nexalloy/revanced/<app>/`.
- **Module Settings UI (Compose)**: `app/src/main/java/io/github/nexalloy/activity/SettingsSchema.kt` and `AppPatchSettingsActivity.kt`. Supports `PatchToggle` (Boolean), `ChoiceSetting` (String single-choice), and `TextSetting` (String text input) persisted via LSPosed `XSharedPreferences` (`PatchExecutor.isPatchEnabled` / `PatchExecutor.getPatchString`).

## Git Workflow

- **Commit after every logical change**: keep commits small, focused, and atomic—stage and commit each completed fix or feature before moving on to the next one.

## Patch & Fingerprint Discipline

1. **Keep patch display names stable**: patch `name` strings double as `SharedPreferences` keys.
2. **Preserve `FingerprintsKt` holder classes** in release builds (ProGuard/R8 rules rely on them for cache keys).
3. **Prefer DexKit fingerprints over hardcoded obfuscated names**: declare fingerprints in `Fingerprints.kt` (`Fingerprint` / `findMethodDirect` / `findMethodListDirect`) so patches survive host app R8 renames and benefit from NexAlloy's fingerprint cache.
4. **Verify Morphe resources on every extension change**: every `str("morphe_...")`, `getStringArray("morphe_...")`, and `ResourceType.DRAWABLE` reference in active Morphe extensions must exist in default `values` / `drawable*` resources. Guarded by `MorpheStringResourcesTest`.
5. **Twitch 32.2.0 notes**:
   - `TwitchHermesSupport` patches `index.android.bundle` at process startup using offsets in `TwitchHermesEdits.kt` (regenerated via `tools/generate_twitch_hermes_edits.py`).
   - Incoming IRC frames (`PRIVMSG`, `CLEARMSG`, `CLEARCHAT`, `ROOMSTATE`) are hooked via the `twitchWebSocketTextMessage` DexKit fingerprint.
   - `app/binaries/tv.twitch.android.app_32.2.0.apk` is available locally for DEX/fingerprint verification.

## On-Device Debugging (ADB + Root/LSPosed)

- **LSPosed module logs**: `/data/adb/lspd/log/modules_*.log` (via `adb shell su -c "tail -n 50 ..."`).
- **Avoid small logcat buffer eviction**: enlarge ring buffer with `adb logcat -G 16M` when capturing startup or toast errors (`morphe:` / `NexAlloy` / `AndroidRuntime`).
- **UI hierarchy inspection**: `adb shell uiautomator dump /sdcard/ui.xml` is useful for inspecting React Native / Compose views (e.g. Twitch's `feed-tabs-following`).
