# Morphe Upstream Exclusions

Baseline compared: `MorpheApp/morphe-patches` **v2.7.0-dev.6** (reference sources under [morphe-patches/patches/src/main/kotlin/](../morphe-patches/patches/src/main/kotlin/)).

NexAlloy is an **LSPosed runtime module** targeting original Play Store signed host APKs rather than repackaged APKs. Upstream Morphe patches listed here are **intentionally not ported** so startup DexKit scans, hook count, and cross-version maintenance remain lean.

## 1. Not Applicable Under LSPosed (Repackaged-APK Only)

These patches exist to solve repackaged-APK, manifest-edit, or non-root GmsCore constraints and do not apply to LSPosed on original signed hosts:

| Scope | Upstream Patch | Reason |
|---|---|---|
| All / Shared | `GmsCore support` | Original signed host uses real Google Play Services. |
| All / Shared | `Clone app` | Requires manifest package renaming at build time. |
| All / Shared | `Custom branding` / `Custom branding name for Reddit` | Launcher icon and app name live in the host manifest/APK resources. |
| All / Shared | `Disable Play Store updates` | Requires modifying APK signature / manifest version metadata. |
| All / Shared | `Change installer source` | Repackaged APK workaround; Play-installed host already has Play Store installer. |
| All / Reddit | `Spoof signature` | Original host already carries its genuine signature. |
| YouTube / Shared | `Spoof video streams` (YouTube), `PoToken provider` | Signed YouTube + GMS does not require non-root GmsCore stream spoofing; avoids heavy WebView/JS PoToken overhead. *(Kept on YouTube Music solely to support Crossfade / non-SABR streams.)* |
| YouTube / Music | `Android Auto`, `Android Auto third-party apps`, `Android Auto parked app mode` | Car head-unit / manifest-declared parked-app features outside phone scope. |

## 2. Intentionally Excluded — High Maintenance Cost or Low Value

These patches are feasible in principle, but carry high cross-version fragility (cosmetic UI/Compose churn, deep bytecode rewrites, or external service dependencies) relative to everyday benefit:

### Shared (`YouTube` / `YouTube Music`)
- `Discord Rich Presence` — external Discord integration.
- `Video effects` — OpenGL shader/EGL hooks; heavy runtime surface and crash risk.
- `Network proxy` — better handled at Android system / VPN layer; known device connectivity issues.
- `Theme` / `Custom font` (YouTube & Music) — resource/theme re-skinning with high upgrade churn.
- `Spoof app version` — frequently causes subtle UI and protocol mismatches on newer builds.
- `Check watch history domain name resolution` — one-off DNS diagnostic helper.
- `Media notification controls` — niche notification/headphone button disabling.

### YouTube
- **Cosmetic / UI skinning (fragile across updates)**: `Glass player control buttons`, `Glass thumbnail badges`, `Player icon style`, `Shorts icon style`, `Change form factor`, `Force animations`.
- **Heavy external / niche features**: `Voice over translation` (Yandex/TTS sync), `Niconico comments` (scrolling chat overlay), `On-the-go player`, `Series tracking`, `Daily video limit`, `Return YouTube Username` (external handle DB), `Ask flyout menu`.
- **Low-frequency micro-tweaks**: `Keyboard shortcuts`, `Override YouTube Music buttons`, `Ungroup notifications`, `Video delay`, `Video bookmarks`, `Loop count`, `Open channel of live avatar`, `Open shared links`, `Open post images in fullscreen`, `Play all`, `Playlist button`, `Fullscreen playlist panel`, `Change picture-in-picture actions`.

### YouTube Music
- **High-fragility UI overhauls**: `Apple Music player`, `Gradient effects`.
- **Niche / external features**: `Ask Music`, `Jam queue sharing` (upstream explicitly unsupported on root), `SoundProof`, `Smart downloads`, `Player view count`, `Playlist tags`, `Share links of other music services`.

### Reddit
Reddit ships frequent Compose + R8 lambda updates, so cosmetic and home-architecture overrides break most often:
- **Home architecture / layout overrides**: `Disable modern home`, `Home feed tabs`, `Hide home tabs`, `Saved tab in Home`, `Customize navigation bar` (glass nav bar), `Tablet grid feed`.
- **Cosmetic / niche tweaks**: `Chat bubbles`, `Rounded post cards`, `See-through status bar`, `Navigation label size`, `Post quick buttons`, `Swipe posts`, `Private browsing mode`, `Hide exit hint`, `Hide in-app toasts`, `Disable swipe to delete notifications`.

## 3. Re-evaluation Criteria

Remove an item from this list and port it only when **all** of the following hold:
1. It solves a real, recurring runtime problem on an original signed host under LSPosed.
2. It translates cleanly to method-boundary / `scopedHook` hooks without brittle mid-method register patching or hardcoded obfuscated class names.
3. Its DexKit scan and upgrade maintenance cost stays proportional to the user value.
