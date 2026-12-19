# Morphe Upstream Exclusions

Baseline compared: `MorpheApp/morphe-patches` **v2.7.0-dev.6** (reference sources under [morphe-patches/patches/src/main/kotlin/](../morphe-patches/patches/src/main/kotlin/)).

NexAlloy is an **LSPosed runtime module** targeting original Play Store signed host APKs (`YouTube`, `YouTube Music`, `Reddit`) rather than repackaged APKs. Upstream Morphe patches listed here are **intentionally not ported** so startup DexKit scans, hook count, and cross-version maintenance remain lean.

## 1. Not Applicable Under LSPosed (Repackaged-APK Only)

These patches exist to solve repackaged-APK, manifest-edit, or non-root GmsCore constraints and do not apply to LSPosed on original signed hosts:

| App | Upstream Patch | Reason |
|---|---|---|
| YouTube, YouTube Music | `GmsCore support` | Original signed hosts use real Google Play Services. |
| YouTube, YouTube Music, Reddit | `Clone app` | Requires manifest package renaming at build time. |
| YouTube, YouTube Music, Reddit | `Custom branding` / `Custom branding name for Reddit` | Launcher icon and app name live in the host manifest/APK resources. |
| YouTube, YouTube Music, Reddit | `Disable Play Store updates` | Requires modifying APK signature / manifest version metadata. |
| YouTube, YouTube Music, Reddit | `Change installer source` | Repackaged APK workaround; Play-installed hosts already have Play Store installer. |
| YouTube, YouTube Music, Reddit | `Spoof signature` | Original hosts already carry their genuine signature. |
| YouTube | `Spoof video streams`, `PoToken provider` | Signed YouTube + GMS does not require non-root GmsCore stream spoofing; avoids heavy WebView/JS PoToken overhead. *(Kept on YouTube Music solely to support Crossfade / non-SABR streams.)* |
| YouTube | `Android Auto parked app mode` | Car head-unit / manifest-declared parked-app feature outside phone scope. |
| YouTube Music | `Android Auto`, `Android Auto third-party apps`, `PoToken provider` | Car head-unit features outside phone scope; external PoToken minter not needed. |

## 2. Intentionally Excluded — High Maintenance Cost or Low Value

These patches are feasible in principle, but carry high cross-version fragility (cosmetic UI/Compose churn, deep bytecode rewrites, or external service dependencies) relative to everyday benefit:

### YouTube
- **Cosmetic / UI skinning (fragile across updates)**: `Theme`, `Custom font`, `Glass player control buttons`, `Glass thumbnail badges`, `Player icon style`, `Shorts icon style`, `Change form factor`, `Force animations`.
- **Heavy / invasive runtime hooks**: `Video effects` (OpenGL/EGL shaders), `Network proxy` (better handled at system/VPN layer), `Spoof app version` (causes UI/protocol mismatches).
- **Heavy external / niche features**: `Discord Rich Presence`, `Voice over translation` (Yandex/TTS sync), `Niconico comments` (scrolling chat overlay), `On-the-go player`, `Series tracking`, `Daily video limit`, `Return YouTube Username` (external handle DB), `Ask flyout menu`.
- **Low-frequency micro-tweaks**: `Check watch history domain name resolution`, `Media notification controls`, `Keyboard shortcuts`, `Override YouTube Music buttons`, `Ungroup notifications`, `Video delay`, `Video bookmarks`, `Loop count`, `Open channel of live avatar`, `Open shared links`, `Open post images in fullscreen`, `Play all`, `Playlist button`, `Fullscreen playlist panel`, `Change picture-in-picture actions`.

### YouTube Music
- **High-fragility UI / skinning**: `Apple Music player`, `Gradient effects`, `Theme`, `Custom font`.
- **Heavy / invasive runtime hooks**: `Video effects`, `Network proxy`, `Spoof app version`.
- **Niche / external features**: `Discord Rich Presence`, `Ask Music`, `Jam queue sharing` (upstream explicitly unsupported on root), `SoundProof`, `Smart downloads`, `Player view count`, `Playlist tags`, `Share links of other music services`, `Check watch history domain name resolution`, `Media notification controls`.

### Reddit
Reddit ships frequent Compose + R8 lambda updates, so cosmetic and home-architecture overrides break most often:
- **Home architecture / layout overrides**: `Disable modern home`, `Home feed tabs`, `Hide home tabs`, `Saved tab in Home`, `Customize navigation bar` (glass nav bar), `Tablet grid feed`.
- **Cosmetic / niche tweaks**: `Chat bubbles`, `Rounded post cards`, `See-through status bar`, `Navigation label size`, `Post quick buttons`, `Swipe posts`, `Private browsing mode`, `Hide exit hint`, `Hide in-app toasts`, `Disable swipe to delete notifications`.

## 3. Re-evaluation Criteria

Remove an item from this list and port it only when **all** of the following hold:
1. It solves a real, recurring runtime problem on an original signed host under LSPosed.
2. It translates cleanly to method-boundary / `scopedHook` hooks without brittle mid-method register patching or hardcoded obfuscated class names.
3. Its DexKit scan and upgrade maintenance cost stays proportional to the user value.
