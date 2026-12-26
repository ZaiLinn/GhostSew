<div align="center">
  <h1>GhostSew</h1>
  <img alt="License" src="https://img.shields.io/badge/License-GPL--3.0-blue.svg">
  <a href="https://github.com/LSPosed/LSPosed"><img alt="LSPosed" src="https://img.shields.io/badge/Requires-LSPosed-8700ff.svg"></a>
  <a href="https://github.com/ZaiLinn/GhostSew"><img alt="GitHub Stars" src="https://img.shields.io/github/stars/ZaiLinn/GhostSew"></a>
  <br>
</div>

Runtime LSPosed patch module originally based on [NexAlloy](https://github.com/NexAlloy/NexAlloy). The original apps stay installed.

> [!NOTE]
> Download a signed APK from [Releases](https://github.com/ZaiLinn/GhostSew/releases) or [build it from source](#building).

## Getting started

Requires a rooted ARM64 device (Android 8.1 / API 27+) and LSPosed supporting Xposed API 101.

1. Install the signed APK and enable **GhostSew** (`io.github.zailinn.ghostsew`) in LSPosed.
2. Select target apps in scope, open GhostSew, and enable desired patches.
3. Force-stop and reopen each target app.

## Supported apps

| App | Package | Reference versions |
| --- | --- | --- |
| YouTube | `com.google.android.youtube` | 21.45.82 |
| YouTube Music | `com.google.android.apps.youtube.music` | 9.46.51 |
| Reddit | `com.reddit.frontpage` | 2026.39.1 |
| Google Photos | `com.google.android.apps.photos` | — |
| Gmail | `com.google.android.gm` | 2026.11.09.1019722178.Release |
| Instagram | `com.instagram.android` | 457.0.0.55.73, 459.1.0.56.68 |
| Threads | `com.instagram.barcelona` | 450.0.0.51.78 |
| Facebook | `com.facebook.katana` | 588.0.0.42.55, 591.1.0.61.56 |
| LinkedIn | `com.linkedin.android` | 4.1.1278 |
| Reader for SCP Wiki | `ca.vsong.scpreader` | 1.6.3 |
| IMDb | `com.imdb.mobile` | 9.3.7.109370600 |
| Wikipedia | `org.wikipedia` | 50625-r-2026-12-14 |
| Quora | `com.quora.android` | 3.2.47 |
| Easy Sudoku | `easy.sudoku.puzzle.solver.free` | 5.87.0 |
| Twitch | `tv.twitch.android.app` | 32.2.0 |
| Medium | `com.medium.reader` | 4.5.1784911247 |
| Tumblr | `com.tumblr` | 47.3.0.110 |
| X | `com.twitter.android` | 12.48.0-prod.01, 12.52.0-prod.01 |
| Pixiv | `jp.pxv.android` | 6.205.0 |

## Patches

### YouTube
- Remove ads
- SponsorBlock
- Return YouTube Dislike
- DeArrow
- Background playback
- Sanitize sharing links
- Bypass link redirects
- Open links externally
- Open system share sheet
- Disable QUIC protocol
- Spoof device dimensions
- Video quality controls
- Playback speed controls
- Force original audio track
- Disable video codecs
- Disable DRC audio
- Skip silence
- Playback buffer settings
- Remember live stream position
- Autoplay control
- Disable / reverse playlist autoplay
- Add to queue
- Swipe controls
- Custom seekbar thumb
- Copy video URL / titles / comments
- Open external downloader
- Download post images & translate posts
- Reload video button
- Disable haptic feedback
- Disable chapter skip on double-tap
- Disable "Continue watching" prompt
- Remove viewer discretion dialog
- Skip live Shorts
- Shorts Download & Clear Screen buttons
- Fullscreen video scale
- Custom player overlay opacity
- Glass-style menus & snackbar tweaks
- App refresh rate
- Caption controls & auto-translate
- Captions in PiP
- Copy / show transcript
- Hide layout components
- Hide video action & navigation buttons
- Change header & wide search bar
- Hide Shorts components
- Hide update screen & disable layout updates
- Hide status bar
- Hide end screen, info cards, autoplay preview & ambient mode
- Hide player popup panels, overlay buttons & flyout menu items
- Hide settings menu items & sign-in to TV popup
- Hide related videos
- Live chat translate
- Feed card layout
- Playback in feeds
- Disable auto feed refresh
- Disable scrolling speed limit
- Restore original titles
- Change start page
- Channel search & whitelist
- Bypass image region restrictions
- Back-to-exit & playback fixes

### YouTube Music
- Remove music video ads
- Background playback
- Hide upgrade button & Premium labels
- Sanitize sharing links
- Open system share sheet
- Disable QUIC protocol
- Exclusive audio playback
- Skip silence
- Disable DRC audio
- Force original audio
- Crossfade
- Smart loudness control
- No automatic mix
- Disable audio ducking
- Pause playback when muted
- Loop playback
- Remember repeat & shuffle state
- Disable swipe to change track
- Disable skip on dislike
- Queue like filter
- Spoof video streams
- Change start page
- Disable auto captions
- Download songs, albums & playlists
- Play album songs
- Audio/video switch
- Open other music player links
- SponsorBlock
- Return YouTube Dislike
- Third-party lyrics
- Apple Music-style artwork
- Hide "Ask for music" shelf
- Miniplayer tweaks
- Hide layout, action, flyout & settings items
- Hide notifications
- Hide & change navigation buttons
- Force portrait orientation

### Reddit
- Hide ads
- Sanitize sharing links
- Start as guest
- Disable home feed auto refresh & refresh on back
- Keep feed position
- Disable post detail swipe
- Disable bottom bar auto hide
- Keyword & flair filters
- Feed auto scroll
- Feed media max height & full-width media
- Show flairs & post text in feed
- Content type filter, snap scrolling & collapsed headers
- Hide navigation buttons, sidebar items & post buttons
- Hide comment flairs, badges & AutoModerator comments
- Colorize comment indent lines
- Hide community highlights, shelves & trending
- Hide interactive & related posts
- Hide answers preview, Ask button & search suggestions
- Settings in sidebar
- Hide premium upsells & suspension banner
- Remember collapsed comments
- Full-screen reply
- Search hidden profiles
- Swipe up for comments
- Media viewer tweaks
- Redgifs audio
- High-quality avatars
- Remove subreddit dialog
- Disable screenshot popup
- Double-tap to upvote, emoji reply & volume-key navigation
- Bottom bar swipe gesture
- Default video quality & video downloads
- Disable trackers & control mature-content dialogs
- Permanently disable NSFW
- Theme, immersive mode & font options
- Custom Feeds row & subreddit create button
- Download location
- Share post content & copy text
- Customize post layout
- Open links directly / externally & system share sheet
- App icon, custom font & force system font
- Post side panel

### Google Photos
- Spoof Pixel XL
- Enable DCIM folders backup control

### Gmail
- Hide ads
- Block remote images
- Hide AI
- Hide upsells
- Mark as read in notifications
- Remove telemetry
- Strip link trackers
- Turn off Smart Compose
- Avoid oversized telemetry batches

### Medium
- Redirect paywalled posts to Freedium

### Instagram
- Highest quality for Reels and Explore
- Hide ads
- Download media
- Hide ads in feed and comments
- Hide Instagram Plus prompts
- Hide suggested posts
- Hide suggested stories
- Hide suggested accounts in DMs
- Hide New message button and suggestions
- Hide suggested accounts in Reels
- Hide suggested people on profiles
- Hide the Explore grid
- Explore without personalization
- Hide paid partnership Reels
- Remove the advertising ID
- Download any story
- Download voice messages
- Save profile picture
- Full resolution photos
- Zoom comment photos
- Keep HDR on photo uploads
- Keep HDR on video uploads
- Upload stories at full quality
- Ask for VP9 instead of AV1
- Record calls
- Sanitize sharing links
- Open links externally
- Don't save recent searches
- Keep photo locations
- Hide reels you've seen
- Don't send reel watch history
- Don't send feed view history
- Don't report screenshots
- Skip the ad data reminder
- Lock your messages

### Twitch
- Fix Home theme flash
- Fix shrunken portrait video
- Third-party emotes (7TV / BTTV / FFZ)
- Third-party emote size
- Chat animation limit
- Hide extensions
- Hide display ads
- Block video ads
- Auto-hide pinned chat messages
- Show deleted messages
- Chat timestamps, badge hiding & spam filter
- Auto-claim channel-point bonuses & Drops
- Background audio
- Lock highest video quality
- Force picture-in-picture
- Autoplay & low-latency controls
- Video diagnostics
- Clip downloads
- Start on Following
- Hide landscape channel info
- Exact viewer & follower counts
- Hide player buttons, Clips tabs, mature prompts, Bits, highlights & sub upsells
- Disable analytics

### Tumblr
- Hide ads
- Hide Tumblr TV
- Hide ad-free banner
- Hide blog notification reminders
- Hide gift prompts
- Hide in-app update prompts
- Hide screenshot share sheet
- Enable premium UI

### Threads
- Hide ads
- Simplified / Traditional Chinese content filters
- Save media
- Max image quality
- Full size profile pictures
- Sanitize sharing links
- Disable screenshot detection
- Disable analytics
- Open links in browser
- Pure black dark mode

### Reader for SCP Wiki
- Hide ads & ad-removal prompts

### Facebook
- Hide People You May Know
- Hide sponsored feed stories & cached ads
- Hide Reels / banner / in-stream / story / Marketplace ads
- Hide stories tray strip
- Download photos
- Download feed videos
- Download reels
- Download stories
- Hide Reels tab, notification dot & feed Reels

### LinkedIn
- Hide sponsored posts
- Hide "Recommended for you"
- Optimize home scrolling

### IMDb
- Hide ads
- Hide rating prompts
- Block tracking
- Disable Braze

### Wikipedia
- High resolution images
- Hide donation requests & Donate menu entry
- Hide Games, feature prompts & surveys
- Keep screen on while reading
- Opt out of experiments
- Block analytics, install-referrer & install ID header

### Quora
- Remove ads
- Filter anonymous answers, reshares, media posts, machine translations & follow suggestions
- Disable video autoplay
- Keep screen on while reading
- AMOLED dark mode
- Block advertising / Android IDs, clipboard reads, WebView debugging, telemetry & trackers
- Disable analytics & update / rating / notification prompts

### Easy Sudoku
- Remove ads
- Disable ad SDK
- Instant rewards
- Reclaim ad banner space
- Disable tracking

### X (Twitter)
- Custom bottom tabs & sidebar hiding
- Original post photos & higher adaptive bitrate
- Batch save media
- Hide promoted posts, accounts & trends
- Hide Who to follow & Videos for you
- Han-language post filter
- Hide Premium button, live/Spaces banner & live video carousel
- Save videos & GIFs
- Sanitize share links & custom sharing domain
- Skip t.co redirects

### Pixiv
- Hide ads
- Unlock popular search sort
- Unlock popular search
- Keep popular search trial
- Search ranking preview
- Download original artwork
- Enhanced viewer with instant zoom
- Novel text copy
- Premium unlock
- AI work flagger
- OLED dark theme
- Browsing history

## Building

Requires JDK 21, Android SDK 37.0, and Build Tools 37.0.0. Keep R8 minification, obfuscation, and resource shrinking disabled.

```sh
./gradlew :app:assembleRelease
```

Output is written to `dist/GhostSew-v<version>.apk`.

## Development

See [DEVELOPMENT.md](DEVELOPMENT.md), [AGENTS.md](AGENTS.md), and [docs/UPSTREAM_SYNC.md](docs/UPSTREAM_SYNC.md).

## ⭐ Credits

Special thanks to [NexAlloy](https://github.com/NexAlloy/NexAlloy) — the original project that GhostSew is based on (itself evolved from ReVancedXposed).  
[DexKit](https://luckypray.org/DexKit/en/): a high-performance dex runtime parsing library.  
[Morphe](https://morphe.software): Transform Your Android Apps  
[ReVanced](https://revanced.app): Continuing the legacy of Vanced at [revanced.app](https://revanced.app)

## License

GPL-3.0 — see [LICENSE](LICENSE).
