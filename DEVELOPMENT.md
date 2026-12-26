# Development Guide

## Contents

- [Quick Commands](#quick-commands)
- [Project Structure](#project-structure)
- [Adding a Patch](#adding-a-patch)
- [Porting Upstream Fingerprints](#porting-upstream-fingerprints)
- [Module Settings (Compose)](#module-settings-compose)
- [Unit Testing & CI](#unit-testing--ci)
- [Startup Cache & Prefetch](#startup-cache--prefetch)
- [Device Benchmarks & Functional Regression](#device-benchmarks--functional-regression)
- [Runtime Hook & Fingerprint Discipline](#runtime-hook--fingerprint-discipline)
- [App Compatibility Notes](docs/APP_COMPATIBILITY_NOTES.md)
- [Upstream Sync Log](docs/UPSTREAM_SYNC.md)
- [Morphe Upstream Exclusions](docs/MORPHE_EXCLUSIONS.md)

## Quick Commands

```sh
# Build Release APK
./gradlew assembleRelease

# APK-free unit tests (no host APKs required)
./gradlew :app:testDebugUnitTest -Pnexalloy.skipApkTests=true

# Full unit + APK fingerprint test suite (requires app/binaries/)
./gradlew :app:testDebugUnitTest
python3 tools/check_test_skips.py

# Core fingerprint verification only (YouTube / YouTube Music / Reddit)
./gradlew :app:testDebugUnitTest --tests io.github.nexalloy.FingerprintsKtTest
```

### Build & Packaging Constraints

- [app/build.gradle.kts](app/build.gradle.kts) packages **`arm64-v8a` only** (`ndk.abiFilters`) and **English (`en`) only** (`androidResources.localeFilters` plus `GenerateStringsTask` filtering to `values` only, omitting non-English `assets/morphe/strings/*.json`) to minimize APK size.

## Project Structure

GhostSew is the product name used by the UI, tools and runtime logs. Keep the JVM package `io.github.nexalloy` stable because persisted finder identities include class names. Existing preference keys, cache files, Gradle options and historical log parsers retain compatibility. Twitch reads `ghostsew-chat-filters.txt` first and falls back to the old filename.

The primary hook entry point is [MainHook.kt](app/src/main/java/io/github/nexalloy/MainHook.kt).

- **Morphe-based apps** (`YouTube`, `YouTube Music`, `Reddit`) and shared DexKit/fingerprint infrastructure live under [app/src/main/java/io/github/nexalloy/morphe](app/src/main/java/io/github/nexalloy/morphe).
- **Other apps** (`Facebook`, `Instagram`, `Threads`, `X`, `Gmail`, `LinkedIn`, `Tumblr`, `Twitch`, `Pixiv`, `IMDb`, `Wikipedia`, `Quora`, `Easy Sudoku`, `SCP Reader`, `Google Photos`, etc.) live under [app/src/main/java/io/github/nexalloy/revanced](app/src/main/java/io/github/nexalloy/revanced) with mirrored tests under `app/src/test/java/io/github/nexalloy/revanced`.
- **Vendored Morphe sources**: [morphe-patches/extensions](morphe-patches/extensions) holds shared extension code organized by app, and [morphe-patches/patches/src/main/resources/addresources](morphe-patches/patches/src/main/resources/addresources) holds in-host preference strings/arrays/drawables.
- Keep both namespaces' `FingerprintsKt` holder classes preserved in release builds, and keep existing patch display names stable because they double as user preference keys.

### Patch Directory Convention

```text
📦io.github.nexalloy.<morphe|revanced>.<app>.<category>
 ├ Fingerprints.kt
 └ SomePatch.kt
```

## Adding a Patch

### Register a New App in Module Scope

- `app/src/main/AndroidManifest.xml`: add `<package>` under `<queries>`
- `app/src/main/res/values/arrays.xml` and `META-INF/xposed/scope.list`: Xposed scope recommendation
- `app/src/main/java/io/github/nexalloy/AppPatchInfo.kt`: register `AppPatchInfo`
- `README.md`: update supported apps & patches

### Minimal Patch Example

`Fingerprints.kt`:

```kotlin
package io.github.nexalloy.morphe.contoso.misc.unlock.plus

import io.github.nexalloy.morphe.Fingerprint

internal object IsPlusUnlockedFingerprint : Fingerprint(
    returnType = "Z",
    strings = listOf("genius"),
)
```

`UnlockPlusPatch.kt`:

```kotlin
package io.github.nexalloy.morphe.contoso.misc.unlock.plus

import de.robv.android.xposed.XC_MethodReplacement.returnConstant
import io.github.nexalloy.patch

val UnlockPlus = patch(name = "Unlock Plus") {
    IsPlusUnlockedFingerprint.hookMethod(returnConstant(true))
}
```

`ContosoHook.kt` & `AppPatchInfo.kt`:

```kotlin
val ContosoPatches = arrayOf(UnlockPlus)

val appPatchConfigurations = listOf(
    // ...
    AppPatchInfo("Contoso", "com.contoso.app") { ContosoPatches }
)
```

## Porting Upstream Fingerprints

Declare reusable fingerprints as named `object`s extending `Fingerprint` (see [FingerprintCompat.kt](app/src/main/java/io/github/nexalloy/morphe/FingerprintCompat.kt)). Inside a patch, `SomeFingerprint.hookMethod(...)` resolves and hooks the method; inside a DexKit context, `SomeFingerprint()` and `SomeFingerprint.run()` resolve a unique method.

- Use DEX descriptors such as `"Z"` and `"Landroid/view/View;"` for types. `parameters = emptyList()` matches zero parameters. A descriptor fragment ending in `;`, such as `"/MusicActivity;"`, matches a type suffix.
- Use `definingClass` for a known class or descriptor fragment, and `classFingerprint` to search classes found by another fingerprint.
- Declare method modifiers with `accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL)` (matches the exact set of flags).
- `strings = listOf("text")` matches full literals in any order; use `string("text", StringComparisonType.CONTAINS)` for substring matching.
- Use `custom = { ... }` for additional DexKit `MethodMatcher` criteria. For multi-step queries or Kotlin filtering, expose results with `findMethodDirect`, `findMethodListDirect`, `findFieldDirect`, or `findClassDirect`.

### Resource Literals

Use `resourceLiteral` to resolve resource IDs when the fingerprint runs (`MainHook` initializes the resource mapping before applying patches):

```kotlin
internal object ToolbarFingerprint : Fingerprint(
    returnType = "V",
    filters = listOf(resourceLiteral(ResourceType.ID, "toolbar")),
)
```

### Instruction Filters & `@StrictQuery`

Use `methodCall`, `fieldAccess`, `opcode`, `checkCast`, `instanceOf`, and `newInstance` to describe instructions in declaration order, with relative locations like `MatchAfterImmediately()` or `MatchAfterWithin(n)`.

```kotlin
@StrictQuery
internal object MotionEventFingerprint : Fingerprint(
    definingClass = "/MusicActivity;",
    filters = listOf(
        methodCall(smali = "Landroid/view/MotionEvent;->getY()F"),
        methodCall(
            smali = "Landroid/view/View;->setTranslationY(F)V",
            location = MatchAfterWithin(8),
        ),
    ),
)
```

Calling `MotionEventFingerprint()` validates instruction sequences via `@StrictQuery` only when multiple candidates remain after signature filtering (a single candidate resolves directly). Use `match()` or `instructionMatches` when you need the matched instructions or want to validate the sequence even for a single candidate.

## Module Settings (Compose)

The module's own settings UI is Jetpack Compose (no XML preference screens). [SettingsActivity.kt](app/src/main/java/io/github/nexalloy/activity/SettingsActivity.kt) renders the app list (Patch Selection ordered before explanatory preferences), [AppPatchSettingsActivity.kt](app/src/main/java/io/github/nexalloy/activity/AppPatchSettingsActivity.kt) renders per-app toggles, and [SettingsSchema.kt](app/src/main/java/io/github/nexalloy/activity/SettingsSchema.kt) holds the data model:

- `AppPatchInfo.userPatches()` lists toggleable patches; each toggle's preference key is the **patch name** with the patch's `use` value as default.
- `SettingSection` / `PatchToggle` describe what Compose renders; the UI is a pure function of `SettingsState`, re-read from `SharedPreferences` via `readSettingsState` after each mutation.
- Reddit resolves its version-specific patch set via `availableSettings(installedPackage, prefs)` before building the schema.
- At runtime, [PatchExecutor.kt](app/src/main/java/io/github/nexalloy/PatchExecutor.kt) reads the same keys via `xposed.getRemotePreferences(packageName)` in `selectEnabledPatches`. Keep schema and executor in sync: a patch only appears in the UI when `isToggleable` is set.

This module UI is separate from the ReVanced/Morphe-style **in-host** settings injected into YouTube, YouTube Music, and Reddit, which still use `PreferenceScreen` and `addresources`.

## Unit Testing & CI

Host APKs are never committed (`app/binaries/.gitignore` ignores `*.apk`, root `.gitignore` ignores `*.apks`/`*.apkm`). The test suite splits automatically at configuration time into two tiers:

- **APK-free tier**: tests that do not reference `FilePathArgumentsProvider`, `ApkContext`, or a `binaries` path. Runs on stock GitHub runners (`.github/workflows/ci.yml`).
- **Fingerprint tier**: tests that open host APKs in `app/binaries/` (including [FingerprintsKtTest.kt](app/src/test/java/io/github/nexalloy/FingerprintsKtTest.kt) for YouTube, YouTube Music, Reddit and X, which writes matched descriptors to `app/build/reports/fingerprints/testDebugUnitTest.json`).

Both CI jobs run `python3 tools/check_test_skips.py` after unit tests. Any skipped test in the XML fails the job. Gradle excludes APK-dependent classes before the hosted run. Tag builds and manual runs with `create_release=true` require signing secrets and signature verification. Only manual artifact-only builds may produce an unsigned APK.

### 运行时冒烟测试（androidTest）

无需设备即可编译设置与诊断测试。依赖已缓存时可加 `--offline`。

```sh
./gradlew --max-workers=2 :app:assembleDebug :app:assembleDebugAndroidTest
python3 tools/run_device_smoke.py
```

连接并授权一台测试设备或模拟器后，脚本会构建并安装两个 debug APK，运行设置页启动、开关持久化、诊断 Provider 和诊断卡 UI 测试，再用 shell UID 尝试写入诊断并检查新增崩溃。多台设备用 `--serial SERIAL`，复用刚编译的包用 `--skip-build`。需要临时 Gradle 仓库配置时可传 `--gradle-init-script PATH`。

遇到正式包签名冲突时脚本立即停止，不会自动卸载 GhostSew。建议使用专用测试设备。脚本保留 debug 主包，只清理本次新装的测试包。测试会恢复诊断快照。LSPosed 在线时会临时切换并恢复一个 YouTube 远程开关，离线时跳过该用例。允许宿主写入的分支通过内部入口验证，真实宿主注入仍需单独验证。

### APK Placement & Skip Checks

- `FingerprintsKtTest` expects plain `.apk` files in `app/binaries/` prefixed with the package name (e.g. `com.google.android.youtube_21.45.82.apk`). Split bundles (`.apks`/`.apkm`) are only supported by tests/audits that explicitly extract `base.apk`.
- Fingerprint and hook tests silently skip (`assumeTrue`) when target APKs are missing. Always run `python3 tools/check_test_skips.py` after `:app:testDebugUnitTest` to verify nothing was silently skipped.

### Comparing host releases

Store both base APKs under their package names with an underscore before the version (for example `jp.pxv.android_6.205.0.apk`, `org.wikipedia_50625-r-2026-12-14.apk`). Keep at most two active versions per host (current + previous transition release) in `supportedVersions` and `testing/fingerprint-baselines/<app>/`; `AppRegistryConsistencyTest` enforces this two-version sliding window along with registry/manifest/scope alignment.

When adding or renaming a host, use the same package and alias in the reflection audit and `tools/triage_apk.py`. Include a `FingerprintTestReport.targets` entry exactly when triage enables baselines. A new target can start without a snapshot. Keep existing snapshot directories under their registered aliases. The APK-free JVM suite checks registration, duplicate entries and snapshot directory names. The Python tool suite compares triage to the Kotlin declarations and checks the source directories. Both run in CI.

For a fast upgrade loop on a newly supplied `.apk` / `.apks` / `.apkm`, start with `tools/triage_apk.py`:

```sh
# Stage base.apk, inspect supportedVersions gates, and run baselines, method drift, reflection audit and app tests
python3 tools/triage_apk.py app/binaries/<App_Version.apks>

# Compare broken classes, string anchors, or resource IDs between previous and new APKs
python3 tools/diff_apk_targets.py app/binaries/<pkg_old.apk> app/binaries/<pkg_new.apk> --class <ClassName> --string <anchor> --resource <name_or_0xid>

# Install newest exact dist/ APK, force-stop/relaunch host, and collect sanitized logcat + LSPosed logs
python3 tools/verify_device.py <app_alias_or_package> --warm-restart
```

To run only the reflection audit for a single host (optionally pinned to a specific APK filename in `app/binaries/`):

```sh
./gradlew --max-workers=2 --offline :app:testDebugUnitTest --tests io.github.nexalloy.ReflectionNameAuditTest -Pnexalloy.reflectionAuditApps=wikipedia -Pnexalloy.reflectionAuditApk=org.wikipedia_50625-r-2026-12-14.apk
```

Omit `reflectionAuditApk` to check every staged version of the selected host. The default suite reports missing hosts. Explicit selections (including `all`) fail on missing APKs. Bulk reflection runs omit Google Photos. Select `googlephotos` individually to audit it. The audit checks the package in the base manifest and follows simple Kotlin bindings, live DexKit results, field types and method returns. It checks public access and known parameter types for methods and constructors. For top-level helpers and primary constructors, it follows a direct `Class<*>` argument when the observed callers agree. The report groups remaining dynamic references by source site and affected APK versions at the end.

Read `app/build/reports/reflection/audit.txt` for per-APK results and source lines. Start with `mismatch`, `missing-class` and `query-error`. Check `optional`, `partial`, `dynamic-name` and `unknown-owner` for features affected by the upgrade. SDK-inherited methods use the test SDK. Direct platform and module references are listed as external. The source scan cannot establish runtime branch reachability or check code in feature splits. Reserve device checks for specific behavior that remains uncertain after review.

Select one or more targets for the extended scan.

```sh
./gradlew :app:testDebugUnitTest --tests io.github.nexalloy.FingerprintsKtTest -Pnexalloy.fingerprintApps=twitch,instagram,threads
./gradlew :app:testDebugUnitTest --tests io.github.nexalloy.FingerprintsKtTest -Pnexalloy.fingerprintApps=all
python3 tools/check_test_skips.py
```

Explicit selections require at least one matching base APK per app. The `all` option scans available targets from `FingerprintTestReport.targets`. The extended scan also checks top-level DexKit queries declared beside hooks, including private fields. Keep optional diagnostic queries marked with `@field:OptionalFingerprint` only when empty results are valid.

Open `app/build/reports/fingerprints/testDebugUnitTest.md` for adjacent version comparisons and the sibling JSON for descriptors, timings and errors. A descriptor change may be a normal R8 rename. Review lost matches and unvalidated entries before enabling an updated host. Version-gated skips are listed separately in JSON. For Twitch, the scan checks the full Hermes bundle identity and each feature's original byte offsets independently. A different bundle requires a fresh review even when some offsets still match.

These checks cover static queries. Verify runtime version gates, reflection, UI behavior and server-driven changes separately.

### Comparing the same APK across GhostSew changes

Run the extended scan before and after changing a fingerprint. Python 3 compares
the results with the snapshots in `testing/fingerprint-baselines/<app>/`. The default
selection includes all supported base APKs present locally. To require specific apps,
pass the same comma-separated selection as the extended scan.

```sh
./gradlew :app:checkFingerprintBaselines
./gradlew :app:checkFingerprintBaselines -Pnexalloy.fingerprintApps=twitter,instagram
```

Review `app/build/reports/fingerprints/baselines.txt` for changes. A new version or
fingerprint is advisory. Changes to a known target, match count, skip status or reason,
missing checks and a changed APK SHA-256 for the same version fail the check. Keep
one build per app and full version name in the selection. A missing local APK is
outside the scan. Missing targets in an explicit app selection fail discovery.
Scan failures stop the Gradle task before comparison. See the test report and
`scanFingerprintBaselines.json` for diagnostics.

Verify intentional changes on the host, including the provenance of a replacement
APK, then record the reviewed selection explicitly. This updates every local version
of the selected apps. Omitting the property records all available supported APKs.

```sh
./gradlew :app:updateFingerprintBaselines -Pnexalloy.fingerprintApps=twitter
git diff -- testing/fingerprint-baselines
git status --short testing/fingerprint-baselines
```

The updater rejects duplicate keys, incomplete scans, failures and unvalidated
results before writing. Review new files as well as diffs. Commit only the reviewed
JSON. Baselines describe static scans and do not certify UI behavior. The self-hosted
CI job only checks snapshots. Run `python3 tools/test_fingerprint_baselines.py` to
exercise the comparator without APKs.

### Method drift during upgrades

Run `python3 tools/triage_apk.py app/binaries/<new.apk>` once. For machine-readable output add `--json <path>` and read `method_drift`. The baseline task measures each matched method once per APK while its DexKit bridge is open. Regular unit tests and production Hooks incur no collection cost. `--skip-gradle` and `--skip-baselines` omit this analysis.

Start with failed fingerprint and reflection checks. Then read the HIGH and MEDIUM summary. Under `app/build/reports/fingerprints/`, `method-drift.txt` and `method-drift.json` give the fingerprint keys, both descriptors, pairing basis, metrics and reasons. A new release can be compared before it has its own baseline. Same-version checks still enforce the APK digest and reviewed targets. Drift warnings never change their exit code.

- For HIGH, inspect the old and new bodies and the Hook's assumptions first. Check for an empty body, a fixed result or lost branches alongside disappearing callers. For MEDIUM, check the affected feature and its tests for evidence of moved work or a bypassed entry point. Reproduce on device if the affected path depends on actual dispatch, user state, server flags or playback timing.
- INFO includes ordinary renaming and small changes. A changed opcode hash alone only shows structural change. The digest ignores NOPs, payloads, operand indexes, registers and encoding widths. Equivalent opcode streams can still call different APIs or use different values.
- Pair by stable fingerprint key and exact descriptor first. Compare renamed methods only for compatible single matches. Ambiguous multi-target groups stay unpaired. A zero caller count means no distinct external direct caller was visible in the base DEX. Self-recursion is separate. A null count means unknown. Reflection, virtual dispatch, JNI, callbacks and splits can all supply calls invisible here.
- For `no_reference`, check for a reviewed older baseline of the same host. For `no_reference_data`, check the shape version and stage the reviewed older APK if the snapshot predates shapes. Its live scan must match the recorded SHA and checks. If ordering is unclear or the APK is older than the available snapshots, avoid drawing an upgrade conclusion. Missing data provides no assurance of safety.

Review `baselines.txt` and `scanFingerprintBaselines.json` before the scoped update above. For a shape-only migration, compare every snapshot after excluding only `methodShapeVersion` and `methodShapes`. Preserve the identity, SHA, descriptors and skip reasons exactly. Keep the two-version limit. Change the independent shape version in Kotlin and Python together if normalization changes. For timing comparisons, pass `-Pnexalloy.methodShapes=false` to the same baseline check and compare scan timestamps separately from Gradle build time.

### Static Toggleability Gate

`PatchExecutor` takes an `android.app.Application` whose stub `android.jar` throws `Stub!`, so `patch { ... }` bodies do not execute in JVM unit tests. Instead, `PatchPreferenceToggleabilityTest` statically checks that every top-level patch registering a preference is toggleable and ratchets the count of uncovered preference patches.

### Host version limits

Declare exact host versions on each patch with `supportedVersions = setOf("32.2.0")`. Add a release to that patch after checking its bindings. Unknown versions skip these patches before prefetch and installation. The settings screen uses the same rule and preserves saved preferences when a patch is unavailable. An incompatible dependency stops its dependent patch.

Omit the version list for portable hooks that validate their targets independently. Resolve required methods and verify types before installing callbacks. For mixed patches, limit only the version-specific branch when the remaining feature works independently. Twitch uses this for native ad responses and Fabric emote rendering. Hermes still requires the supported release and the matching bundle hash. Reddit retains its existing Compose architecture check.

## Startup Cache & Prefetch

- **Debug** resolves fingerprints on every process start without reusing persisted prefetch plans.
- **Release** reads the packaged query stamps only when validating a changed installation or recording new results. An unchanged installation uses its existing fast lookup path. The first launch after the schema 6 migration rebuilds the cache once.
- The build hashes compiled fingerprint classes, direct finder initializers and their transitive helpers before D8. On upgrade, only matching descriptors survive. Changed queries resolve on demand. Keep dynamic query inputs in the cache key and explicitly invalidate the engine for dependencies invisible to bytecode inspection, such as reflective lookups by name.
- A host update, engine change (including the local DexKit AAR), missing previous identity or unusable stamp index requires a full rebuild. Unstamped packages retain the module-wide fallback. The startup counters `cache_retained` and `cache_invalidated` count descriptors compared during incremental validation. `cache_misses` counts lookup attempts on the patch thread.
- Apps with every toggleable patch disabled skip the cold-start toast, native index, and prefetch entirely (re-enabling requires restarting the host app).
- Successful patches record demanded fingerprints and direct finders. Release rescans select up to 1,536 entries for enabled patches. Class loading has a 2 s budget and up to two query workers share a 15 s budget. These budgets are checked between operations. An individual native call can take longer.
- Keep query identities consistent across all accessors (full JVM name for fingerprints, JVM owner + property name for direct finders). The query cache retains up to 1024 entries on demand.

### Host cold-start blocking audit

- After `attachBaseContext`, `MainHook` and `PatchExecutor` still read package metadata, remote preferences and the local preference map synchronously. On a changed installation, stamp validation can also read the module APK. These costs can precede the reported `total_ms`.
- Before host `Application.onCreate`, the patch thread waits up to 500 ms for speculative indexing and planning (`prewarm_wait_ms`). If early preparation was missed, queries resolve on demand. Toast dispatch has no acknowledgement wait.
- Required hooks still run synchronously. A cache miss can wait for synchronized DexKit creation, native indexing, class initialization or an in-flight query via `FingerprintQueryCache`'s unbounded future wait. The prewarm timeout cannot bound these operations or rule out ANRs.
- The patch thread signals cancellation and hands off cleanup. A daemon waits for planning, batch seeding and all workers before saving caches and closing DexKit. A stuck query can retain the bridge. An early process kill can lose cache updates and require another scan. Startup `drain_ms` measures cancellation. `save_ms` measures background cache persistence, excluding worker waits and bridge closure. It is zero when no save is scheduled and null while pending or on failure. Only the diagnostics sender waits up to 2 s for the result. Later completions remain visible in the `GhostSew cache save` log. Worker counters are snapshots and query statistics may be absent during cleanup.
- Compare fresh, rescan and warm runs on the same device and host version. Inspect main-thread traces alongside `cache_load_ms`, `prewarm_wait_ms`, `patches_ms` and `patch_cpu_ms` before attributing delays to indexing.

## Device Benchmarks & Functional Regression

### Startup Benchmarks

Connect an authorized rooted device with the signed Release module enabled (`fresh` clears only the module query cache; `rescan` clears identity while preserving prefetch plans):

```sh
python3 -m unittest discover -s tools -p 'test_*.py'
python3 tools/benchmark_startup.py --label release-warm --rounds 5
python3 tools/benchmark_startup.py --label release-rescan --mode rescan --rounds 3
python3 tools/benchmark_startup.py --label first-install --mode fresh --rounds 1
```

Reports and raw logs are written to `app/build/reports/startup/`. Warmups are excluded from medians. "Warm" means a warm fingerprint cache (the host process is still cold-started by Android). Use `--require-first-frame` to fail when `am start -W` times out during a long rescan. `GhostSew startup:` JSON logs cache hits/misses, lazy bridge creation, stage times, prefetch counts, lock wait, evictions, and inclusive query work.

### Functional Regression

Track manual device cases in `testing/functional_cases.json` (`passed`, `blocked`, `not_run`; previous APK reports cannot satisfy a new APK). Restore any changed settings and pass `--settings-restored`:

```sh
python3 tools/record_functional_result.py --case music.background --status passed \
  --detail 'Playback advanced while the launcher was visible for 15 seconds'
```

Evidence (screenshot, foreground activity, module identity, host version) is saved under `app/build/reports/functional/`.

## Runtime Hook & Fingerprint Discipline

### Parameterized fingerprint caching

Singleton fingerprints use the fully qualified class name. For queries whose arguments vary, implement `ParameterizedFingerprintKey` and include every variable input in `cacheArgument`. A dynamic query without this key is resolved on demand and only cached by instance within the active DexKit bridge. Test distinct queries against the host APK, then recreate them in reverse order and verify their cached descriptors.

### Hook target validation

1. Resolve required targets together before registering the first callback. DEX instruction references may name a subclass that inherits the target. The shared resolver walks superclasses for methods and fields, then checks the nearest declaration for the exact parameter order and return or field type, including on cache hits. Constructors must be declared on the referenced class. Fixed fingerprint constraints are checked again. Dynamic suppliers stay on the DexKit discovery path.
2. Declare assumptions made by the callback using the helpers in `HookTargets.kt`. Shared hook entry points reject fields and abstract methods. Abstract methods remain available as discovery anchors.
3. Keep optional features independent. Use `memberOrNull` for optional discovery and preflight each required group before installation. A mismatch stops the affected patch and its dependents. Other top-level patches continue. Preflight cannot undo registrations if the hook backend itself fails during installation.

```kotlin
val setter = ::twitchVideoAdVast.method.requireHookable()
    .requireSignature(String::class.java, returns = Void.TYPE, static = false)
val owner = setter.declaringClass.requireSubtypeOf(View::class.java)
val session = owner.getDeclaredField("adSessionId")
    .requireField(String::class.java, receiver = owner).apply { isAccessible = true }
```

`requireSignature` checks exact arity, including zero. A null parameter matches one unknown type. Use primitive class tokens for DEX primitives. A receiver requires an instance member usable on that class. Use `requireSubtypeOf` for assignability. Keep checks out of hot callbacks.

Search LSPosed logs for `Incompatible hook target`. Compare the expected and actual signatures against the host APK. Cover incompatible shapes in `HookTargetsTest`, verify host-specific relationships in the app's APK tests, and run `:app:checkFingerprintBaselines` to detect discovery changes. Matching signatures alone cannot establish callback behavior.

### Global Rules

1. **Narrow Base DexKit Queries (Heap & Stack Safety)**
   - Always constrain base `Fingerprint` queries with `accessFlags`, `returnType`, `parameters`, `definingClass`, or `strings` so native candidate counts stay in single digits (`<= 10`).
   - Instruction `filters` decode FlatBuffers instructions per candidate on the JVM; overly broad base queries can exhaust host heap or trigger GC/stack crashes.
   - Use `@StrictQuery` when instruction sequences disambiguate candidates, `@SkipTest` for intentional multi-match (`matchAll`) fingerprints, `@AllowAbstract` (or `@get:AllowAbstract` on top-level properties) only for interface/abstract methods invoked via reflection (never hook abstract methods), and `@RequireAppVersion` / `@TargetApp` for version/host scoping.
2. **Fail-Closed Runtime Semantics**
   - Xposed hooks cannot add interfaces to host classes or synthesize bytecode classes at runtime. Translate upstream helper interfaces via `before`/`after` hooks, `scopedHook`, or `WeakReference`-backed proxies (`createProxy`).
   - Prefer install-time setting checks when a disabled feature would otherwise hook high-frequency UI, layout, or touch methods.
   - `watchHookSettings` retains live preference listeners and updates removable hook groups (including on preference removal/reset). Managed scoped hooks own both outer and inner registrations; do not leave shared inner dispatchers installed after disabling. Never resolve DexKit fingerprints from a preference listener after the startup bridge has closed.
3. **Patch Ordering, Resources & UI Constraints**
   - Patches registering `PreferenceScreen` entries must run **before** `SettingsHook` (which closes `PreferenceScreen`).
   - Patches registering `insertLiteralOverride` rules must run **before** `FeatureOverride`.
   - Every preference title/summary key must exist under `morphe-patches/patches/src/main/resources/addresources` (`key = null` preferences keep `titleKey`/`summaryKey` null unless explicitly provided).
   - Locale-overridden `Configuration` contexts must retain module `ResourcesLoader` / asset paths so module drawables and layouts remain resolvable.

### Module-Specific Invariants

- **YouTube swipe controls**: register settings before the all-off installation check; keep host hooks when any zone, swipe seeking, replay button, or supported legacy swipe needs it (replay swipe sub-option changes live; only swipe seeking needs the scrubber bridge).
- **YouTube timestamp & haptic**: timestamp hiding installs no time-counter hook while off; haptic feedback installs hooks per enabled disable option and global `Vibrator` hooks only when all five options are enabled (with a weak constructor tracker for live tap-and-hold changes).
- **Music A-B loop**: resolve members at startup and use `SwitchableHookGroup` to toggle draw/formatter/seek/touch hooks live; retain preference listener strongly, keep shared video observers, and clear stale loop points/long presses on disable.
- **Reddit filters & settings UI**: keyword text collection is independent of community filtering; flair collection stays active for remember-seen even with empty rules (removing rules must not clear remembered flairs or disable other consumers). Do not add horizontal slide transitions to the Reddit settings dialog (omitted to avoid rendering ghosting).

For per-app version bindings and historical verification logs (Facebook, X, Instagram, Tumblr, Twitch), see [docs/APP_COMPATIBILITY_NOTES.md](docs/APP_COMPATIBILITY_NOTES.md).
