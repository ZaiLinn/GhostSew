# Regression & Upgrade Playbook

Detailed per-host upgrade lessons, regression investigation procedures, and shared infrastructure checks distilled from past NexAlloy incidents. Read the matching section before modifying the corresponding subsystem.

## Investigating a Reported Regression

1. **Start where the user saw the problem.** Record the host and module versions, menu path, current value, and reproduction steps. Distinguish NexAlloy module toggles from Morphe settings inside the host. If the user identifies a setting, test that hypothesis first. Treat simultaneous symptoms separately until evidence links them (a PoToken toast alone does not explain a silent audio track).
2. **Collect evidence before changing state.** For silent playback, correlate the host PID, media session, active AudioTrack, output route, and stream mute state using `adb shell dumpsys media_session` and `adb shell dumpsys audio`. A playing session with `mutedState:clientVolume` points to app-side volume. Check Player settings and the final volume write; a fade-in log reaching 1.0 only describes that stage of the pipeline.
3. **Isolate one variable.** Prefer the host UI so preference listeners run. Keep the track, route, and system volume fixed. Compare the original state, one changed setting, and the restored state. Restart the host for startup-only settings. Warn before a test may restore sound. Avoid unrelated changes to playback, queues, or preferences.
4. **Leave the device in a known state.** Restore temporary changes and verify them by reading back the setting. If ADB disconnects, report the last confirmed state and any outstanding changes. Keep visitor IDs, tokens, private settings, and account details out of logs shared with the user.
5. **Separate mitigation from recovery.** For missing PoTokens, record the failing stage and sanitized error category. Test that retries are bounded, cached successes remain usable, a later request can recover, and unrelated exceptions remain visible. Suppressing the toast or adding a delay establishes only a mitigation.

## Instagram and Facebook Version Upgrades

### Establish What Changed

- Verify the package, version name, and code in the supplied base APK. Keep each version under `app/binaries/` and inspect splits if a target is missing. Test the previous and new APKs independently. Keep Instagram and Facebook evidence separate even when features share a name.
- Inventory every registered patch, including disabled defaults, dependencies, and shared readers under `revanced/meta/`. Compare settings keys, defaults, and version gates on both releases and an unknown version. Extending `supportedVersions` only makes a patch selectable.
- Trace each changed target from its caller to the value consumed by the host. Check receiver, argument order, return and field types, null behavior, model keys, and resource names. Prefer stable strings, `resources.getIdentifier(...)` (including Redex split types like `drawable.3`), and structural signatures. Isolate unavoidable version-specific bindings and test them against each APK (Facebook 588's download icon ID `0x7f1a02ef` selected a close icon on 591).

### Test Beyond Fingerprint Matches

- Exercise the production reflection checks and field reads with representative objects. Instagram 459 replaced 457's typed `Media.A3C()` with `Bu7(int): Object` keyed by the hash of `image_versions2`; a leftover zero-argument check broke both full-resolution photos and Story downloads. Test every consumer of a changed binding, including missing values and the original host fallback.
- Check the arity a reflective call really makes, not the one the source suggests. Kotlin passes `invoke(target, EMPTY_ARGS)` as one argument holding an empty array, not as zero arguments, so a zero-parameter `Method` throws and the call site silently falls back while tests that only assert the target exists keep passing. Inspect the compiled bytecode (`javap -c`) and drive the production path with a fake object through real reflection, as `CallRecordFrameReflectionTest` does; a reference to the wrong call shape broke call recording on 457 and 459 for about five seconds into each call.
- Check the direction of a scoped hook. The outer method is the call that opens the scope and carries the context the filter needs (the Reels network callback with the viewer's module name); the inner methods are the ones it calls whose results are filtered (the page fetchers). Registering them the other way round installs one scope per fetcher, filters nothing, and still logs as if the patch worked. Build the two sides in one named helper (`ReelsPageScope`) and assert the split, so a swapped argument is a test failure rather than a silent no-op.
- Test interacting toggles separately and together. Count registrations on each actual method. On Instagram 459 two filters each registered 36 outer callbacks, exceeding the observed LSPosed limit of 64; use one outer scope per filter with distinct inner methods. Verify local seen-state recording still runs when history upload is blocked.
- Assume every process runs your install-time work. Modules apply per process, so a startup sweep of a shared directory races with itself: claim a file with an exclusive lock before publishing or deleting it, and put the lock in a sidecar because closing any descriptor of the file drops the process's POSIX locks on it mid-work. A time-based freshness window alone cannot protect a recorder whose bytes pause during a quiet call.
- Judge a finished container by its structure, not by searching for a marker. An `mdat` payload can spell `moov`; walk top-level MP4 boxes by their sizes instead. Keep "can't read this now" separate from "this is corrupt" so a transient `IOException` never deletes a valid recording.
- Classify a failed copy at the failing call, not at the caller. A download's read errors belong to the source and its write errors to the phone's storage; wrapping the whole loop at one end mislabels timeouts as a full disk and refused MediaStore rows as an expired link.
- Check the action behind each menu item. On Facebook, Reels and Story use different listener slots, attachment lists require `getTreeList`, and the player manager exposes the current player indirectly. Verify the selected media, click handler, duplicate prevention, and preservation of existing host actions.
- Audit ads by surface and by path, including cached feeds, direct insertions, paginated results, and asynchronous requests. Follow changed match counts into callers. Facebook 591 moved a video ad request into a worker and inlined a second Story parser. Preserve shared metadata builders, completion callbacks, and `Future` return contracts. Test that ordinary content survives. Record unverified placements separately.

### Check Startup Cost and Report Evidence

- Compare per-query timings in `scanFingerprintBaselines.json` on the same APKs before and after changes. Narrow searches to classes identified by strings and batch related lookups. Verify descriptor sets and counts before accepting a speedup. Offline query totals exclude parts of startup and cannot establish device launch time.
- Run the relevant Instagram, shared Meta, or Facebook tests, `PatchVersionTest`, and the per-app baseline check. With a device, inspect LSPosed and host logs by process after a fresh scan and a cached restart, then exercise the affected features. Group repeated toasts by patch and stack trace.

## YouTube and YouTube Music Regression Checks

### Hook Semantics

- Trace each changed setting from the visible label through its stored key, default, availability, reader, hook, and final host behavior. Check the sibling host for the same assumption, but verify each APK independently. Compare the original patch's injection point with the runtime hook; DEX registers, receiver objects, and zero-based hook arguments can refer to different values.
- Inspect the caller, parameter types, units, null branch, and downstream consumer. In Music 9.46.51, zeroing `args[2]` muted playback. In YouTube 21.45.82, applying `zeroOf` to the configuration object at `args[1]` had no effect. All three versions return unnormalized volume when track metadata at `args[0]` is null — recheck this branch on upgrades. If the signature or behavior is unknown, preserve host behavior and report the unsupported path.
- Test enabled and disabled states, including mute, partial and full volume, track changes, and Music crossfades. `MusicNormalizationTest` and `YouTubeNormalizationTest` check argument preservation; confirm actual playback separately.
- **Hot-loop hook cost (`SkipSilencePatch`)**: Upstream static smali can call a helper inside `SilenceSkippingAudioProcessor.isNoise(B, B)` cheaply, but hooking it at runtime runs LSPosed trampolines + reflection `Field.getShort`/`setShort` per PCM sample (48–96 kHz) on `ExoPlayer:Playback`. A deep `AudioTrack` buffer (e.g. 500 ms) hides the stall on audio while video frames freeze for 100–480 ms. Hoist adaptive threshold updates to `queueInput(ByteBuffer)` and `onFlush()`, and preserve each instance's original threshold (`AdaptiveSilenceThreshold`) so a flush reset to `64` does not permanently latch the field.

### Settings Ownership and Ordering

- The merged resource build keeps the first definition of a name. Give differing labels and arrays host-specific resource names while preserving stored preference keys. Check titles, summaries, export notifications, and label/value order in both hosts. Test fresh defaults, retained values, and removed values after upgrade. Music Start page offers Default, Home, and Library; preserve YouTube's own choices.
- The executor runs a dependency once, potentially before its registry position. YouTube's `PreferenceScreen.close()` snapshots the screens; keep it in `finalizeYouTubeSettings` at the end of `YouTubePatches`. Check a late setting with an early dependent enabled and disabled (`YouTubeSettingsTest` checks registry order only).
- Register a shared control once through its common dependency. Test each parent alone and both together. Preserve deliberate sharing such as the SponsorBlock and DeArrow private user ID. For apparently unused settings, check dynamic lookup, custom preferences, and version gates before removing an entry.
- Search all writers of a feature flag before registering an override and check whether their version ranges overlap. Related-video flags `45614162` and `45661108` need both the filter and action-bar rules. Test neither, either, and both enabled, both registration orders, and both original flag values. Preserve deliberate precedence for other flags.

### Preference Audit

- Run `python3 tools/check_music_preferences.py --app youtube --variant Release` and `--app music --variant Release` after resource generation finishes. The script scans literal declarations and generated XML; inspect helper-created entries, dynamic speed/caption lists, and packaged resources separately. Verify that a selection survives restart and changes behavior.
- Compare expected queries with the actual scan by package and version. Same-package tests can hide application classes in a separate JAR. Include direct queries outside `Fingerprints.kt` and packages without that file. Investigate missing checks before updating snapshots.

## Shared Hook Resolution and Cache Regression Checks

In 2.1.125, restricting method lookup to the class named in the DEX reference broke multiple YouTube patches through a shared dependency. YouTube's `RecyclerView.setPadding` and YouTube Music's `FrameLayout.findViewById` both resolve to methods declared on `View`; fingerprint baselines stayed green because discovery succeeded before reflection failed.

- Preserve superclass lookup for methods and fields in `HookTargets.kt`. Check the nearest declaration against the exact parameter and return or field types. Reject private ancestor members. Resolve constructors only on the referenced class.
- Use `Fingerprint.persistentKey` for on-demand queries. Only singleton queries can rely on class name alone. Include every variable input in `ParameterizedFingerprintKey.cacheArgument` or bypass persistent caching (Reddit's `getOver18`, `getSearchIncludeOver18`, and two settings queries previously shared one cache entry).
- When changing shared resolution or caching, run `HookTargetsTest`, `FingerprintCacheKeyTest`, and `RedditNewFingerprintsTest` alongside `:app:checkFingerprintBaselines`. Exercise DEX-to-reflection lookup on fresh and cached descriptors, including inherited methods and invalid signatures, and verify parameterized queries resolve correctly in reverse order.
- When changing persisted query identities, bump `FINGERPRINT_CACHE_SCHEMA` in `morphe/FingerprintCacheKey.kt` and keep shared resolver inputs in the code stamp calculation in `app/build.gradle.kts`.

## Dynamic Proxy and Compose Hook Regression Checks

In Reddit 2026.39.1, tapping Upvote inside a post detail screen crashed immediately because `CollapseAllCommentsPatch`'s `Function0` `Proxy` omitted `Object` methods and returned `null`. Initial composition hid the bug because Compose compared the new `ActionBarAction` (`Lq10`) against `Composer.Empty`; the first recomposition called `Lq10.equals` → `Intrinsics.areEqual(proxy, proxy)` → `proxy.equals(proxy)`, throwing `NullPointerException` when ART unboxed `null` to `boolean`. A follow-up audit also caught two bugs in `CustomizePostLayoutPatch` (`Arrangement.Horizontal`'s default `spacing(): Float` method hitting `else -> throw UnsupportedOperationException` under `RowMeasurePolicy`, and `redditMovedVote` never being cleared across repeated `Ll20.c` calls) plus three YouTube/YouTube Music proxies missing `Object` methods.

- **Always handle `Object` methods on `Proxy.newProxyInstance`**: Unless the handler delegates every unmatched call to a real target object, explicitly handle `equals` (`proxy === args?.firstOrNull()`), `hashCode` (`System.identityHashCode(proxy)`), and `toString` (non-null label) before dispatching interface methods. Never let `equals`/`hashCode`/`toString` fall through to side effects (such as `AutoSongVersionPatch.onQueueChanged()`) or return `null` for primitive return types. For host `Function0<Unit>` proxies, return the host `kotlin.Unit` singleton (`classLoader.loadClass("kotlin.Unit").singletonOf()`).
- **Inspect every method on proxied host interfaces, including Kotlin default methods**: `java.lang.reflect.Proxy` routes interface default methods (such as Compose `Arrangement.Horizontal`'s `()F` spacing getter `Lig3.a()F`) to the `InvocationHandler` instead of executing the bytecode default body. Disassemble the interface and its callers before throwing `UnsupportedOperationException` in an `else` branch.
- **Consume per-composition extras once on shared composables**: When a `scopedHook` intercepts a helper composable called multiple times inside the same outer method (e.g., Reddit's `Ll20.c` used for comment, Collapse All, Repost, Share, and Mod buttons inside `Ll20.f`), clear one-shot `outerParam` extras (`setObjectExtra(key, null)`) immediately upon consumption — even on early-return branches such as hidden buttons — so subsequent calls and interacting patches do not duplicate UI.
- **Unit-test proxy contracts and audit sibling sites before packaging**: Extract `internal` proxy and state helpers so JVM unit tests directly exercise `Intrinsics.areEqual(proxy, proxy)`, `equals(other/null)`, `hashCode()`, `toString()`, default interface methods, and repeated invocations. When fixing one broken proxy or hook pattern, scan sibling patches across the repo and inspect `git status` for unrelated dirty files *before* running `:app:assembleRelease` so Release packaging runs once at the end.

## Host-Specific Notes

### Twitch 32.2.0

- `TwitchHermesSupport` patches `index.android.bundle` at process startup using offsets in `TwitchHermesEdits.kt` (regenerated via `tools/generate_twitch_hermes_edits.py`). Recheck the Hermes bundle identity and original bytes before changing offsets.
- Incoming IRC frames (`PRIVMSG`, `CLEARMSG`, `CLEARCHAT`, `ROOMSTATE`) are hooked via the `twitchWebSocketTextMessage` DexKit fingerprint.
- Keep the third-party picker coordinated with the native chat tray. Exact typed matches render inline without appending a space. The chat animation limit applies only to message rows.

### Wikipedia 50625

- `HighResolutionImages` upgrades `200px`–`1919px` Wikimedia thumbnails to the standard `1920px` step via `coil3.network.NetworkFetcher.<init>` (native views and gallery) and `OkHttpWebViewClient.request` (inline article WebView), each guarded in its own `runCatching` block.
