# App Compatibility & Verification Notes

Per-app version notes and historical verification logs split out from [DEVELOPMENT.md](../DEVELOPMENT.md).

## YouTube 21.45.82 and Music 9.46.51

Both hosts use the shared Litho text adapter. YouTube also registers RenderNext adapters for
paint units, layers, images, text and node views. A server experiment can change the renderer
per item. A successful fingerprint scan only confirms the targets in the APK.

### Device checks

1. Enable **Hide layout components** in the module. Force-stop and reopen YouTube after installing
   the module. In Morphe → Feed, compare the same channel with **Hide 'Members only' videos**
   off and on. The default is off. Check that regular uploads remain, member cards and their
   shelf header disappear, and scrolling leaves no blank rows. Repeat on Home and related videos.
2. Open Downloads offline. A normal download must remain visible even when the template contains
   a membership icon. Verify that a channel's Posts tab still loads, and Library filters stay
   confined to the intended tab.
3. Toggle **Hide view count** and **Hide upload time** separately and together on RenderNext
   video cards. Check that the channel name and title remain. These hooks target the subtitle
   of supported card templates. Other renderers and Shorts shelves can still show metadata.
4. To confirm renderer coverage, briefly enable **RenderNext logging** in debugging settings.
   Look for `RenderNext element` locally. A missing marker leaves the RenderNext path unverified.
   Disable logging afterwards. Logs can contain screen text and should be redacted before sharing.
5. Force-stop and reopen Music. Check that a download menu reflects changes to download state
   without needing YouTube to run. Repeat a warm start of each host to exercise cached lookups.

6. Under Feed, enable the video long press menu and Watch later button. Restart YouTube.
   Verify a long press opens the correct menu and a scroll cancels it. On a test video,
   add and remove Watch later, then confirm the list contents. Recycle rows by scrolling
   and check the button and engagement counts still belong to the right video.
7. Copy a video title and a comment, then download a post image. Compare the copied text
   and saved image to the selected item. Verify the normal tap action is unchanged.
8. Check restored titles and DeArrow with a slow connection. Scroll rows out of view and
   back while a title is pending. Verify the placeholder clears, the icon changes the
   intended thumbnail, and tapping nearby still opens the correct video. Check translated
   messages in live chat and replay without scrolling to force a redraw.
9. On an editable test playlist, try the widened handle and optional row long press.
   Verify the new order after reopening the playlist, then restore the original order.
   Check the trailing menu, normal scrolling, search results and a read-only playlist.
   Classic rows get wider handles. Row long press targets Litho and RenderNext hosts.
10. With the local patches enabled, smoke-test AiSList, Glass, SponsorBlock and downloads
    after a cold start and a warm restart.

### Feed, captions and chat checks on YouTube 21.45.82

- With the old community-post switch enabled, upgrade and check all four page switches.
  Disable one, restart, and confirm it stays disabled. Check channel community pages and
  individual posts still open. Repeat on a clean profile with every switch off.
- Under Feed, set the duration limits to 1 and 2 minutes. Check 59, 60, 120 and 121 seconds.
  Compare Home, related videos, Subscriptions and Search individually. Check a view-count
  limit with both plain and abbreviated counts. Zero disables that end of the range.
- Enable the unwatched toolbar toggle, restart, and test at 90 percent. Refresh the page
  after toggling. Unknown progress, mixes and playlists should remain. Check the toolbar
  after moving from Search into a channel and back.
- Enable thumbnail scrubbing and restart. Check horizontal dragging after a short hold,
  normal vertical scrolling, two-finger cancellation, and the long press menu. Verify
  preview-only mode and release-to-play separately. Check a missing storyboard.
- Enable transcript search and restart. Search from the transcript panel and the player menu.
  Select a matching line and verify its playback time. Repeat after switching videos.
  For in-app downloads, select a language and restart. Check a new multilingual download,
  a video missing the language and a previously cached download.
- Translate and restore a community post on both renderers. Recycle its row. Check comment
  preview text and carousel filters, then reopen chat with all messages enabled and disabled.
  Check the four Library menu items independently. Disable vertical Shorts swiping and
  verify autoplay and ordinary lists still scroll.

### Upgrading after a gap

Keep the existing reference APK while testing the candidate. Compare both directly with
`tools/diff_apk_targets.py` and the fingerprint scan. Use numeric version thresholds for
known API transitions and validate actual method shapes before hooking. In 21.45.82 the
enablement check takes a byte array. A host using a stream reader needs separate validation
of the caller, offset, length and nesting checks. Verify each host independently before
promoting a candidate. Intermediate APKs are unnecessary for this comparison.

## Facebook & X (Twitter)

Facebook ad filtering is registered through `AppPatchInfo`, per-app patch toggles, the Xposed scope list, and Android package queries. The Facebook patches reuse `PatchExecutor`, cached direct finders, and `hookMethod` with no separate discovery/cache/settings service.

The 1.27 ad anchors remain in `revanced/facebook/ad/Fingerprints.kt`. On 588, reject static `(int)->String` string-table helpers and distinguish void Reels dispatchers from the `ListenableFuture` query factory. Legacy ad-break state-machine rules run only below major version 588; keep these legacy paths when adding newer bindings. The old `fb_in_content_ads` render anchor cannot hook the three-argument event builder bearing the same literal on 588.

Use an extracted **base.apk** from each supplied APKS for focused tests:

```sh
ANDROID_HOME=/path/to/android-sdk \
FACEBOOK_TEST_APK=/path/to/facebook-588-base.apk \
X_TEST_APK=/path/to/x-12.52.0-base.apk \
./gradlew --offline --no-daemon :app:testDebugUnitTest \
  --tests 'io.github.nexalloy.revanced.facebook.ad.*' \
  --tests 'io.github.nexalloy.revanced.twitter.*' \
  --tests 'io.github.nexalloy.PatchPlanAndRegistryTest'
```

`X12480FingerprintTest` and `X12520FingerprintTest` check the current X fixtures. X 12.52 reorders the Home banner parameters and drops one Compose flag. Its player adds a second no-argument void method, so we identify menu dismissal by the flow write. The model regression covers independent ad/language filtering, conversation root preservation, supplementary Han text, module metadata, and null child preservation. Shared hook installation is marked complete only after each boundary hook succeeds; missing/ambiguous Home scope bindings fail visibly instead of installing an inert filter.

These checks do not establish device behavior, server experiment coverage, or compatibility of unprovided older Facebook APKs. Input identities, matched methods, and test results are recorded in `testing/facebook-twitter-compatibility.json`.

### X Home Live Banner (2.0.155)

The original video-carousel switch does not control the Home live/Spaces pill. On 12.46.1, `BroadcastPillPressScale` identifies its UI class; the 14-argument `(Flow, callbacks, Modifier, boolean, Composer, int, int)` function is the complete Home bar renderer. The patch skips this whole composable while retaining the original switch hooks as the legacy path. Its patch name stays unchanged so existing preferences survive updates; actual player methods are not hooked.

### X Media Downloads & Search Filtering (2.0.158)

The media patch resolves video/GIF model variants, downloadability, gallery Save, and the immersive video action through semantic fingerprints. It enables the native Save menu for downloadable GIFs, selects the highest-bitrate MP4 variant, and writes directly to MediaStore `Movies/X` (reusing shared background executor and toast helpers; does not use the Downloads provider). Pending MediaStore rows are removed on failure, and empty/truncated responses fail validation before publishing.

`Filter Chinese search results` is registered separately from `Filter Chinese posts`, preserving the existing preference key. The shared URT batch hook admits `SEARCH_TOP`, `SEARCH_LATEST`, and `SEARCH_MEDIA`; the new flag alone controls language filtering in those scopes (people/list searches and profile scopes are excluded). Han classification follows the donor behavior, including traditional Chinese and Japanese kanji.

## Instagram (2.0.160–2.0.162)

IG photo saving refreshes authenticated media-info candidates in the download worker, preserves returned signed URLs, and selects only higher-area photos for the active media ID. Session authorization is attached only to the fixed Instagram media-info endpoint with redirects disabled; it is never logged or forwarded to CDN downloads. Uses a bounded streaming reader compatible with older supported Android releases.

## Tumblr 47.3.0.110 (2.0.163–2.0.165)

Tumblr 47.3.0.110 exposes `getTimelineObjects(): List` on concrete rumblr models. The shared hook filters exact ad enum types and the wrapper's sponsored-label flag without mutating source lists or pagination; unknown/null entries and failed model reads are retained. `WrappedTimelineResponse.getInterstitialAd` is nullable and its separate slot returns null.

`AdFreePromptView.show()` and `PremiumPromptView.show()` transition their bottom sheets from hidden (5) to collapsed (4); skipping these methods and hiding their own views suppresses the upsell without touching subscription/account state.

The two toolbar entry points use shipped resource names `tumblrmart_button_top_bar` and `premium_button_top_bar`. The patch hides only views with those resource IDs from the main activity's view tree after creation and layout changes (including asynchronous fragment binding), hooking `RootActivity.onCreate` directly (`JumpoffActivity` is only a launcher trampoline). `com.tumblr` must appear in both manifest queries and `META-INF/xposed/scope.list`.

## Twitch 32.2.0 (2.0.166)

`revanced/twitch/` reuses the app registry, patch toggles, DexKit cache, and hook DSL. Native AdEdge responses use the existing `zr.a` no-ad outcome after parsing (consuming response bodies); only display and VAST success outcomes change while errors remain intact. Browse filtering guards merged lambda `ajj` branch 26 and its typed Optional payload. Native ad containers collapse to zero height.

RN `TwitchVideoAdView.setVastXml` skips player creation and posts the matching generated/legacy completion event; a weak per-view gate deduplicates props and cancels stale callbacks, with event failure falling back to host playback. These hooks do not remove server-stitched live segments.

```sh
TWITCH_TEST_APK=/path/base.apk ./gradlew :app:testDebugUnitTest --tests 'io.github.nexalloy.revanced.twitch.*'
```

The 32.2.0 obfuscated bindings require revalidation on other Twitch versions. Add Twitch to LSPosed scope after installing.
