<div align="center">
  <h1>NexAlloy</h1>
  <img alt="License" src="https://img.shields.io/badge/License-GPL--3.0-blue.svg">
  <a href="https://github.com/LSPosed/LSPosed"><img alt="LSPosed" src="https://img.shields.io/badge/Requires-LSPosed-8700ff.svg"></a>
  <a href="https://github.com/ZaiLinn/NexAlloy"><img alt="GitHub Stars" src="https://img.shields.io/github/stars/ZaiLinn/NexAlloy"></a>
  <br>
</div>

**ZaiLinn's personal fork of [NexAlloy](https://github.com/NexAlloy/NexAlloy) — an LSPosed runtime module, powered by Morphe, ReVanced, and beyond.**

> [!NOTE]
> **Source-only fork.** This repository publishes **source code only** — no prebuilt APKs or releases are provided here. Build it yourself (see [Building](#building)).

>[!IMPORTANT]  
> - This is **NOT an official Morphe or ReVanced project**, do not ask their developers for help.  
> - **Root access** with an **LSPosed-compatible framework** is strictly **required** to use this module!  
> - This is an Xposed-style **runtime hook module**, not a patcher/build-time patch framework.  

## Supported apps

| App | Package | Tested version |
| --- | --- | --- |
| YouTube | `com.google.android.youtube` | 21.45.82, 21.49.128 (APK fingerprint tests) |
| YouTube Music | `com.google.android.apps.youtube.music` | 9.46.51 |
| Reddit | `com.reddit.frontpage` | 2026.39.1 |
| Google Photos | `com.google.android.apps.photos` | — |
| Gmail | `com.google.android.gm` | 2026.11.09.1019722178.Release |
| Instagram | `com.instagram.android` | 457.0.0.55.73 |
| Threads | `com.instagram.barcelona` | 450.0.0.51.78 |
| Facebook | `com.facebook.katana` | 588.0.0.42.55 |
| LinkedIn | `com.linkedin.android` | 4.1.1278 |
| Reader for SCP Wiki | `ca.vsong.scpreader` | — |
| IMDb | `com.imdb.mobile` | 9.3.7.109370600 |
| Wikipedia | `org.wikipedia` | 50619-r-2026-11-18 |
| Quora | `com.quora.android` | 3.2.47 |
| Easy Sudoku | `easy.sudoku.puzzle.solver.free` | 5.87.0 |
| Twitch | `tv.twitch.android.app` | 32.2.0 |
| Pinterest | `com.pinterest` | 14.45.0 |
| Tumblr | `com.tumblr` | 47.3.0.110 |
| X | `com.twitter.android` | 12.46.1-prod.01 and 12.48.0-prod.01 |
| Pixiv | `jp.pxv.android` | 6.205.0 |

> [!TIP]
> The versions above are the validation targets; individual features and server experiments can differ. Facebook 588 has static/fingerprint and unit coverage; legacy 1.27 rules are retained, but older Facebook APKs have not been revalidated. Selected X features were also checked on a connected device. Reddit enables its modern patch set on `2026.30.0` and later; older or unreadable versions fall back to core patches.

## Patches

### YouTube

The advanced quality menu uses the active player's menu for regular videos and Shorts. Filtering fully hidden Feed items also clears their reserved spacing.

**Ads & privacy**
- Remove ads (with AI channel filtering and reporting, AiSList)
- SponsorBlock
- Return YouTube Dislike
- DeArrow (alternative titles and thumbnails)
- Remove background playback restrictions
- Sanitize sharing links (remove tracking query parameters)
- Bypass link redirects
- Open links externally
- Open system share sheet
- Disable QUIC protocol
- Spoof device dimensions

**Playback & video**
- Remember video quality changes; show video quality button; show advanced video quality menu; hide Premium video quality label
- Custom playback speed; remember playback speed; playback speed dialog button; replay slower on double-tap
- Force original audio track
- Disable video codecs
- Disable DRC audio
- Skip silence
- Playback buffer settings
- Remember live stream position
- Autoplay control
- Disable playlist autoplay / reverse playlist autoplay

**Player & interaction**
- Add to queue
- Swipe controls
- Seekbar with custom thumb
- Copy video url player button
- Copy video titles and comments
- Open external downloader app
- Download post images, translate posts
- Reload video button
- Disable haptic feedback
- Disable chapter skip on double-tap
- Disable "Continue watching" prompt
- Remove viewer discretion dialog
- Skip live Shorts
- Fullscreen video scale
- Custom player overlay opacity
- Glass-style menus, snackbar tweaks
- App refresh rate

**Captions**
- Disable auto captions
- Preferred caption language
- Auto-translate captions, translated caption pens
- Captions in PiP
- Copy transcript / show transcript
- Stable caption blocks, captions after seek

**Layout & hiding**
- Hide layout components
- Hide video action buttons
- Hide and change navigation buttons
- Change header
- Wide search bar
- Hide Shorts components; disable Shorts resuming on startup; Shorts autoplay control; open Shorts in regular player
- Hide update screen; disable layout updates
- Hide status bar
- Hide timestamp, end screen cards, end screen suggested video, info cards, autoplay preview, rolling number animation
- Hide player popup panels, player overlay buttons, player flyout menu items, related video overlay, ambient mode
- Hide settings menu items, sign-in to TV popup
- Hide related videos
- Live chat translate

**Feed & navigation**
- Feed card layout
- Playback in feeds
- Disable auto feed refresh
- Disable scrolling speed limit
- Restore original titles
- Change start page
- Channel search
- Channel whitelist
- Bypass image region restrictions

**Fixes**
- Back-to-exit gesture, like button, media session stop, delayed ping crash, PiP chat bar, playback speed while playing

### YouTube Music

**Ads & privacy**
- Remove music video ads
- Remove background playback restrictions
- Hide upgrade button, 'Get Music Premium' label
- Sanitize sharing links
- Open system share sheet
- Disable QUIC protocol

**Playback & audio**
- Enable exclusive audio playback
- Skip silence
- Disable DRC audio
- Force original audio
- Crossfade between tracks, with optional fades on pause and resume and crossfade when seeking.
- Smart loudness control adjusts the normalization target and caps gain for quiet tracks.
- No automatic mix keeps the chosen song in the queue and moves suggestions to autoplay.
- Disable audio ducking
- Pause playback when muted
- Loop playback
- Remember repeat and shuffle state
- Disable swipe to change track in the player and miniplayer
- Disable skipping to the next track when disliking a song
- Queue like filter
- Spoof video streams
- Change start page
- Disable auto captions

**Downloads & features**
- Download songs, albums, and playlists, with external downloader and export options
- Play album songs
- Audio/video switch with optional background search for matching versions and a Wi-Fi-only option.
- Open Spotify, Apple Music, and Deezer track, album, and artist links in YouTube Music. Enable **Open other music player links**, then use **Share → Play on YouTube Music** or select the supported links in Android’s NexAlloy app settings.

**Integrations**
- SponsorBlock
- Return YouTube Dislike

**Lyrics**
- Third-party lyrics with a live strip below the Now Playing title, word highlight modes, share cards, fullscreen covers, and offset adjustment.
- Improved word timing and Japanese romaji alignment. The Gemini connection test uses the latest Flash alias.

**Layout & hiding**
- Apple Music-style artwork
- Hide the **Ask for music** shelf.
- Miniplayer: custom color, forced miniplayer, swipe to dismiss, previous/next buttons
- Hide layout components
- Hide music action buttons
- Hide flyout menu components
- Hide settings menu items
- Hide notifications
- Hide and change navigation buttons
- Force portrait orientation

### Reddit

**Core (all supported versions)**
- Hide ads
- Sanitize sharing links
- Start as guest

**Feed** (full feature set)
- Disable home feed auto refresh
- Disable refresh on back
- Keep feed position
- Disable post detail swipe
- Disable bottom bar auto hide
- Keyword filters, flair filters
- Feed auto scroll
- Feed media max height, full-width feed media
- Show flairs in home feed

**Hiding** (full feature set)
- Hide navigation buttons, sidebar components, post buttons
- Hide comment flairs and badges, AutoModerator comments
- Colorize comment indent lines
- Hide community highlights, community menu badge, communities shelf, trending shelves
- Hide interactive posts, related posts section
- Hide answers preview, ask button, "People also search for", Reddit search
- Settings in sidebar
- Hide premium upsells

**Interaction** (full feature set)
- Remember collapsed comments
- Full-screen reply
- Search hidden profiles
- Swipe up for comments
- Media viewer: keep in subreddit, hide components, black background, fade
- Redgifs audio
- High-quality avatars
- Remove subreddit dialog
- Disable screenshot popup

**Misc** (full feature set)
- Download location
- Share post content, copy text
- Customize post layout
- Open links directly / externally, system share sheet
- App icon, custom font, force system font
- Post side panel
- Debugging

### Google Photos
- Spoof Pixel XL (unlock device-specific features)
- Enable DCIM folders backup control

### Gmail
- **Hide ads** disables server ad fetches, AdItemsCoordinatorImpl lookups, and suppresses locally cached Promotions/Social/inbox ad teasers.
- **Block remote images** forces account settings to "Ask before displaying external images" so tracking pixels do not load automatically.
- **Hide AI** hides Gemini, Help me write, Polish, summaries, the AI inbox, Gemini replies, search/toolbar Gemini buttons, and Meet's Ask Gemini button.
- **Hide upsells** hides dismissible storage nags, the account menu storage card, Google AI Pro (Gemini) upsells, and Workspace upgrade offers.
- **Mark as read in notifications** adds a "Mark as read" action to new-mail notifications for Exchange, IMAP, and POP3 accounts.
- **Remove telemetry** disables message link-click tracking, surveys (HaTS), in-app promo fetches, and GrowthKit start-up.
- **Strip link trackers** unwraps `google.com/url` redirects and strips `utm_*` and click-tracking query parameters before opening message links.
- **Turn off Smart Compose** forces Smart Compose and Smart Reply preferences off.
- **Avoid oversized telemetry batches** switches Clearcut telemetry delivery to Gmail's native per-event IPC path so accumulated batches do not hit `TransactionTooLargeException`.

### Medium
- **Redirect paywalled posts to Freedium** automatically opens paywalled Medium posts in Medium's built-in WebView via Freedium mirrors (`freedium-mirror.cfd`, `freedium.cfd`, `freedium.net`) with automatic mirror fallback.

### Instagram
- Hide ads
- Download the active feed photo, carousel slide or video through the post menu (**Download media**, Instagram 457.0.0.55.73).
- Photo downloads refresh media information using the current Instagram session and select a higher-resolution signed candidate when available. The reported example was verified at **2048×1184**, compared with the previous 1080×624 preview. Downloads save to `Pictures/Instagram` or `Movies/Instagram` without the system Download Manager.
- **Instagram: Hide ads in feed and comments** removes sponsored posts, reels, stories and the ad in comments in one switch.
- **Instagram: Hide Instagram Plus prompts** removes the Meta Plus subscription upsell prompts.
- **Instagram: Hide suggested posts** filters suggested/shopping/survey units out of the feed parser (27 unit kinds in one switch).
- **Instagram: Hide suggested stories** drops suggested-user stories from the stories tray.
- **Instagram: Hide suggested accounts in DMs** removes account suggestions from the inbox and Messages search.
- **Instagram: Hide New message button and suggestions** hides the button and suggestion rows in the new-message and group pickers.
- **Instagram: Hide suggested accounts in Reels** removes follow suggestions between reels and from the empty Friends tab.
- **Instagram: Hide suggested people on profiles** removes suggested accounts and the person-plus button on profiles, plus the Suggested tab in follow lists.
- **Instagram: Hide the Explore grid** clears the grid on the Search tab while keeping search and its results available.
- **Instagram: Explore without personalization** removes search and end-of-results recommendations ("You may also like").
- **Instagram: Hide paid partnership Reels** filters reels flagged as paid partnership or boosted out of the Reels feed.
- **Instagram: Remove the advertising ID** answers the ad-ID reader with a zeroed ID and limit-tracking enabled, and no-ops the framework measurement manager.
- **Instagram: Download any story** adds a **Download** row to the story viewer menu and saves photos to `Pictures/Instagram` or videos to `Movies/Instagram`.
- **Instagram: Download voice messages** adds a Save action for permanent voice messages and stores them as audio files.
- **Instagram: Save profile picture** adds a **Save profile picture** row to the profile menu and saves the largest available picture to `Pictures/Instagram`.
- **Instagram: Full resolution photos** makes photo downloads pick the highest-resolution signed candidate.
- **Instagram: Zoom comment photos** opens comment photos in a fullscreen pinch-zoom viewer instead of the small overlay.
- **Instagram: Keep HDR on photo uploads** and **Keep HDR on video uploads** stop Instagram from stripping HDR from your own uploads.
- **Instagram: Upload stories at full quality** removes the compression ceiling for story uploads.
- **Instagram: Ask for VP9 instead of AV1** reports no AV1 hardware decoding so the server sends VP9 video instead.
- **Instagram: Record calls** adds a record button to the call screen and saves call audio as M4A in `Music/Instagram`.
- **Instagram: Sanitize sharing links** strips click-tracking parameters from shared permalinks.
- **Instagram: Open links externally** opens external links in the system browser instead of the in-app one.
- **Instagram: Don't save recent searches** keeps accounts and tags you open from search out of the Recent list.
- **Instagram: Keep photo locations** stops Instagram from stripping location metadata from your photos.
- **Instagram: Hide reels you've seen** hides repeat recommendations in the Reels tab. **Don't send reel watch history** and **Don't send feed view history** suppress viewing reports.
- **Instagram: Don't report screenshots** stops the screenshot listeners from reporting what you screenshot.
- **Instagram: Skip the ad data reminder** dismisses the periodic "ad data" consent prompts without answering them.
- **Instagram: Lock your messages** rewrites DM notifications to show only "New message" (notification content hiding; biometric chat locking is not available as a runtime hook).
- The story download, profile picture and call recording bindings were checked offline against Instagram 457.0.0.55.73. Device verification of these fixes is pending.

### Twitch

- **Fix Home theme flash** (on by default) keeps the status bar and bottom tabs from switching to dark when navigating to or resuming Home in light mode.
- **Third-party emotes** (off by default) shows 7TV, BetterTTV and FrankerFaceZ emotes in incoming live chat on Twitch 32.2.0. It requests public global and channel sets by numeric channel ID, including source channels in shared chat. The patch never sends chat text to emote providers. Tap a third-party emote in chat (or long-press a suggestion) for its name, provider, available author details and copy actions. Tap the grid at the end of the chat field to browse persisted recent emotes (also recorded from sent messages) and the channel and global sets for each provider. Typing any substring shows a Frosty-style image-only suggestion bar above the composer (up to 40 matches, prioritizing exact > prefix > substring and channel > global); exact-cased matches hide the bar and render inline immediately. Emote height scale (`1.5x` / `1.85x` / `2.1x`) is configurable in NexAlloy's Twitch options. Third-party animations loop independently in each visible message, and zero-width modifiers stack on both third-party and native Twitch emotes.
- **Hide extensions** hides the live player’s extension entry and keeps shared chat available.
- **Hide display ads** filters feed ads, hides browse and Following Headliners, collapses native ad containers, and disables live side panels and Skyline banner ads.
- **Block video ads** skips client-side native VAST video/audio responses and the React Native VAST player through its completion event.
- **Auto-hide pinned chat messages** (on by default) hides each chat pin locally after one minute or when it expires, whichever comes first. Other viewers keep their own view of the pin.
- **Chat & rewards** adds chat timestamps, anti-delete (**Show deleted messages** to keep `CLEARMSG`/`CLEARCHAT` messages), **Hide chat badges**, **Filter chat spam** (bot commands, repeated-word flood, and custom keywords in NexAlloy's Twitch options), and auto-claims eligible channel-point bonuses and Drops.
- **Playback** adds background audio, **Lock highest video quality** (with configurable `Highest` / `1080p` / `720p` cap), **Force picture-in-picture**, controls for autoplay and low latency, video diagnostics, and clip downloads to `Downloads/Twitch`.
- **Interface** adds **Start on Following**, **Hide landscape channel info** (hides the streamer/title/tags panel below the player in landscape), shows exact viewer and follower counts, and hides selected player buttons, Clips tabs, mature-content prompts, Bits tipping, chat highlights, and subscription upsells.
- **Disable analytics** blocks selected analytics and crash reports while preserving watch-time events.
- Adapted for 32.2.0. Server-stitched live pre-roll/mid-roll ads are not covered by these hooks.

### Tumblr

- **Hide ads** filters sponsored and Blaze posts, native ad placements, ad mediation items and sponsored timeline banners, removes nullable timeline interstitial slots, suppresses ad-free/Premium bottom prompts, and hides the TumblrMart/Premium toolbar icons.
- Separate switches hide Tumblr TV, the ad-free banner, blog notification reminders, gift prompts, in-app update prompts, and the screenshot share sheet.
- **Enable premium UI** displays the local Premium badge and settings entry as cosmetic changes.
- Uses the existing NexAlloy patch toggles and model fingerprint resolution; pagination and unknown timeline items are preserved.

### Pinterest

- **Hide feed and search ads** removes promoted Pin rows while keeping row IDs, deduplication indexes and pagination aligned.
- **Download videos and original images** upgrades the native **Download image** action to save an available original to `Pictures/Pinterest` and saves progressive MP4 videos to `Movies/Pinterest`.
- **Download pins** adds a separate download action for videos on story Pin pages. **Long-press download** adds a grid shortcut, and **Download board** saves up to 500 loaded Pins per board.
- **Original-quality images** and **Best video quality** request the largest available media. Pins can also display image dimensions and posting dates.
- **Feed filters** hide AI-labeled Pins, shopping and product Pins, and video Pins.
- **Links & privacy** adds direct link copying and separate switches to strip link tracking, disable analytics, and hide the advertising ID.
- **Fix network failure callback** completes failed pre-header Cronet requests with their original `CronetException` instead of throwing a `NullPointerException` on a missing `UrlResponseInfo`.
- Adapted for 14.45.0 with static and unit coverage. Original-image downloads require a valid CDN response, and video downloads require an available progressive file.
- Pinterest is included in LSPosed's recommended scope; reinstall the module and reopen LSPosed to refresh the list.

### Threads
- Hide ads
- Separate simplified and traditional Chinese content filters
- **Save media** adds a **Save media** row to the post menu for the largest photo, highest-resolution progressive video, or supported media on each carousel page. Files go to `Pictures/Threads` or `Movies/Threads`.
- **Max image quality** makes the photo picker always choose the largest available size.
- **Full size profile pictures** opens the HD avatar in a module-provided fullscreen zoom viewer instead of the small native circle; the plain avatar is the fallback when no HD image exists.
- **Sanitize sharing links** strips tracking parameters (`xmt`, `slof`, `igsh`, `igshid`, `igsi`, `fbclid`) from shared permalinks at the parser, clipboard, share chooser and activity-start exits.
- **Disable screenshot detection** stops the app's screenshot observers and, on API 34+, the framework screen-capture callback, so screenshotting anything is not reported.
- **Disable analytics** redirects the Pigeon event and MQTT logging endpoints to `https://127.0.0.1:1/`.
- **Open links in browser** opens external links cleaned of click-tracking in the system browser instead of the in-app browser, with the in-app browser activity as a fallback redirect.
- **Pure black dark mode** turns the dark theme's background and surface colors pure black.
- Anchors were verified against Threads 450.0.0.51.78 (string-literal fingerprints need no guard; obfuscated-name targets are version-guarded and skip with a log on other versions).

### Reader for SCP Wiki
- Hide the bottom ad banner and ad-removal prompts through the app's existing ads-removed state.

### Facebook

- Hide sponsored feed stories and cached ads, Reels/banner ads, in-stream ads, story ads and Marketplace ads.
- Hide the stories tray strip (Create story, Music, friend requests) at the top of the feed.
- **Download photos** adds photo downloads to the viewer on 588.0.0.42.55. On Android 10 and later, the post menu can save all eligible photos to `Pictures/Facebook`.
- Ports the Facebook App Ads Remover 1.27 ad rules and adds 588-specific signature checks. Older rules remain; older host APKs and device behavior require separate validation.

### LinkedIn

- Hide sponsored posts in native and server-driven feeds and remove **Recommended for you** from Home.
- **Optimize home scrolling** skips speculative layout of off-screen feed cards.

### IMDb

- Hide ads and rating prompts.
- Block tracking and disable Braze.

### Wikipedia

- Hide donation requests, the **Donate** menu entry, Games, feature prompts, and surveys with separate switches.
- Keep the screen on while reading articles and opt out of app experiments.
- Block usage analytics and install-referrer tracking, and suppress the install ID header with a separate switch.

### Quora

- Remove ads and filter anonymous answers, reshares, picture or video posts, machine-translated answers, and follow suggestions.
- Disable video autoplay and keep the screen on while reading. An AMOLED dark mode is also available.
- Block advertising and Android IDs, clipboard reads by Quora pages, WebView debugging, app telemetry, tracking jobs, and web trackers. Separate switches disable analytics and update, rating, and notification prompts.

### Easy Sudoku

- **Remove ads** suppresses banners, interstitials, and app-open ads. **Disable ad SDK** skips AppLovin MAX initialization and preloading.
- **Instant rewards** grants hints and other rewards normally tied to watching ads.
- **Reclaim ad banner space** removes the reserved strip from the board, tutorial, initial guide, and cross-hatching lesson.
- **Disable tracking** limits advertising ID access and disables measurement.

### X (Twitter)
- Hide promoted/RTB/Jetfuel timeline items and conversation ads.
- Filter Han-language posts while keeping the opened conversation's root post. A separate search-results patch controls Top, Latest and Media searches.
- Hide the Home Premium upgrade button, live/Spaces banner and live video carousel.
- Save videos and GIF media through the native Save menu to `Movies/X` (GIF media is provided by X as MP4). Downloads write directly to MediaStore and do not require the system Download Manager.
- Data filtering follows the XHideAds source; host methods resolve through NexAlloy fingerprints and share one set of hooks.
- X 12.48.0 adds two metadata fields to timeline modules. The filter preserves those fields when rebuilding a module after removing items.

### Pixiv
- **Hide ads** disables the obfuscated `!isPremium` ad gate so feed rectangle, manga/novel grid, related-works self-serve, bottom overlay banner and AppLovin interstitial ads stop loading, and keeps the bottom bar flush at the screen bottom.
- **Unlock popular search sort** makes Popular, Male-oriented and Female-oriented selectable in the search sort menu. Pixiv still determines the order returned for the account.
- **Unlock popular search** exposes the Popular tab for illustration and novel searches and makes it request `popular_desc`. Pixiv can return date-ordered results for free accounts, so the results can match Newest.
- **Keep popular search trial** pins the 7-day popular-search trial countdown so a trial account keeps the trial version of the Popular tab instead of the paywall once the trial expires.
- **Search ranking preview** is off by default. To show Pixiv's free popularity preview, enable it in NexAlloy's Pixiv settings, then force stop and reopen Pixiv. It automatically applies **Unlock popular search** and handles standard `popular_desc` requests for illustrations and novels. The preview returns about 30 works on a single page. Male-oriented and Female-oriented use separate sort values.
- **Download original artwork** adds a download button to the illustration/manga detail screen that saves the original-size image.
- **Enhanced viewer with instant zoom** shows the standard-resolution artwork as an instant placeholder while the original loads, with zoom gestures.
- **Novel text copy** re-enables long-press text selection in the novel body, caption and series text.
- **Premium unlock** emulates client-side Pixiv Premium membership (premium flags answer true; mute-list limits raised), so premium-gated UI stops nagging.
- **AI work flagger** marks AI-generated works in feed and search grids with an `[AI]` badge and dims their thumbnails (fixed defaults: badge on, 25% dim, no auto-block, empty blacklists).
- **OLED dark theme** replaces the dark theme's surface and background colours with pure black (resource-ID override plus colour-value matching in night mode).
- **Browsing history** records opened illustrations, manga and novels into a local history (200 entries) and takes over the member-limited browsing-history page with a local list (view-only, no covers).
- All Pixiv anchors were re-verified against 6.205.0 (the source patches target 6.202.x/6.203.0); obfuscated-name targets are version-guarded and skip with a log on other versions. Device verification is pending.

## Source layout

Application patches live under `app/src/main/java/io/github/nexalloy/`. The upstream release reference for the Morphe source is [v2.5.0](https://github.com/MorpheApp/morphe-patches/releases/tag/v2.5.0).

- `morphe/`: YouTube (`youtube/`), YouTube Music (`music/`), Reddit (`reddit/`) and shared patch infrastructure.
- `revanced/`: Facebook (`facebook/`), LinkedIn (`linkedin/`), X (`twitter/`), Tumblr (`tumblr/`), Twitch (`twitch/`), Pinterest (`pinterest/`), Gmail (`gmail/`), Pixiv (`pixiv/`), SCP Reader (`scpreader/`), Instagram (`meta/` + `instagram/`), Threads (`meta/` + `threads/`), IMDb (`imdb/`), Wikipedia (`wikipedia/`), Quora (`quora/`), Easy Sudoku (`sudoku/`) and Google Photos (`googlephotos/`).
- `AppPatchInfo.kt` registers each app's patch list. Tests mirror the application package directories under `app/src/test/java/io/github/nexalloy/`.

## Building

Requirements: Android SDK, JDK 17+.

```bash
# Production release APK (R8 disabled)
./gradlew assembleRelease

# Fast local iteration APK (same release signing, R8 disabled)
./gradlew assembleFastRelease
```

- Versioned APKs are archived automatically under `dist/Release/`, `dist/fastRelease/`, and `dist/debug/` (preserving every build).
- Release signing is configured via a `signing.properties` file at the repo root (see `app/build.gradle.kts` for the expected keys). Without it, configure your own signing config.
- The LSPosed module ID is `io.github.zailinn.nexalloy`; enable it for the apps listed above and reboot.

### Fingerprint tests

The module locates hooks with [DexKit](https://luckypray.org/DexKit/en/) fingerprints, which are verified against real APKs placed in `app/binaries/` (not included in this repository):

```bash
./gradlew :app:testDebugUnitTest
```

## Development

See [DEVELOPMENT.md](DEVELOPMENT.md) and [AGENTS.md](AGENTS.md) for the project structure, build commands, and patch conventions.

## ⭐ Credits

[NexAlloy](https://github.com/NexAlloy/NexAlloy): the upstream project this fork continues (itself evolved from ReVancedXposed).  
[DexKit](https://luckypray.org/DexKit/en/): a high-performance dex runtime parsing library.  
[Morphe](https://morphe.software): Transform Your Android Apps  
[ReVanced](https://revanced.app): Continuing the legacy of Vanced at [revanced.app](https://revanced.app)

## License

GPL-3.0 — see [LICENSE](LICENSE).
