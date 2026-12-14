#!/usr/bin/env python3
"""Regenerate TwitchHermesEdits.kt from the pinned Lurk transforms and the local Twitch HBC bundle."""

from pathlib import Path
import json
import re
import subprocess
import sys
import tempfile

UPSTREAM = "3f41bdeabba5e86fbe285578bdfa2a077a08f546"

if len(sys.argv) != 4:
    raise SystemExit("usage: generate_twitch_hermes_edits.py <Lurk checkout> <stock index.android.bundle> <Gradle compiler lib>")
upstream, bundle, compiler_lib = (Path(arg).resolve() for arg in sys.argv[1:])
revision = subprocess.check_output(["git", "-C", str(upstream), "rev-parse", "HEAD"], text=True).strip()
if revision != UPSTREAM:
    raise SystemExit(f"Lurk must be checked out at {UPSTREAM}")

root = upstream / "patches/src/main/kotlin/io/github/jordanwoodson/patches"
twitch = root / "twitch"

def transform(path, function, keys):
    source = (twitch / path).read_text()
    constants = [re.search(r'^private const val '+key+r' = .+$', source, re.M)[0] for key in keys]
    start = source.index("internal fun HermesBundle." + function + "(")
    return "\n".join(constants) + "\n" + source[start:]

with tempfile.TemporaryDirectory() as work:
    work = Path(work)
    definitions = {
        "Highlights": ("highlights/HideChatHighlightsPatch.kt", "hideChatHighlights",
                       ("HYPE_TRAIN", "LEADERBOARDS", "SUB_NOTICES", "PINNED_CHEERS", "WATCH_STREAKS")),
        "Mature": ("mature/HideMatureWarningPatch.kt", "hideMatureGate", ("KEY",)),
        "Controls": ("player/HidePlayerButtonsPatch.kt", "hidePlayerButtons", ("CLIP", "CAST", "SHARE", "CHAT_MODE_POPUP")),
    }
    sources = []
    for name, spec in definitions.items():
        path = work / (name + ".kt")
        path.write_text("package io.github.jordanwoodson.patches.twitch.shared\n\n" + transform(*spec))
        sources.append(path)

    (work / "PatchException.kt").write_text(
        "package app.morphe.patcher.patch\nclass PatchException(message: String): RuntimeException(message)\n"
    )
    (work / "Generate.kt").write_text("""package io.github.jordanwoodson.patches.twitch.shared
import io.github.jordanwoodson.patches.twitch.clips.*
import java.io.File

fun main(args: Array<String>) {
    val bundle = HermesBundle(File(args[0]).readBytes())
    bundle.hideClipDiscoveryTabs()
    bundle.hideClipShelves()
    bundle.hideBitsInterface()
    bundle.hideSubscriptionInterface()
    bundle.hideChatHighlights()
    bundle.hideMatureGate()
    bundle.hidePlayerButtons()
    with(bundle) {
        // Only showExtensionsEntry. TheatreContent checks isSharedChatActive separately.
        replace("TheatreContent", "hide_extensions", hex("45 67 21 5d 7a 80"), hex("96 67 96 67 96 67"))
        // Disable streamDisplayAdsEnabled and enableStreamDisplayAds before layout and ad coordination.
        replace("useLeftThirdSda", "hide_display_ads", hex("45 09 06 02 ad f9"), hex("96 09 96 09 96 09"))
        replace("useTheatrePlayer", "hide_display_ads", hex("45 4e 18 49 ad f9"), hex("96 4e 96 4e 96 4e"))
        replace("TheatrePlayerControls", "hide_display_ads", hex("45 24 11 1f d7 8c"), hex("96 24 96 24 96 24"))
        // Return false before the Skyline layout allocates a banner slot.
        replace("skylineBannerSlotAvailable", "hide_display_ads", hex("89 02 01 44 01 02 00 70"), hex("96 01 76 01 00 00 00 00"))
        // Redirect only the FeedAd match to the existing return false at +99.
        replace("isEdgeVisible", "hide_display_ads", hex("91 07 ea 4c 01 00 d3 1f 0b 07"), hex("91 07 ea 4c 01 00 d3 1b 0b 07"))
        // Return an empty array so the feed coordinator has no ad slots to request.
        replace("extractAdSlots", "hide_display_ads", hex("93 04 93 05 08 00 00 00"), hex("08 00 00 00 76 00 00 00"))
        // Set adsSuppressed for both warm and active Headliner paths.
        replace("useFollowingTabData", "hide_display_ads", hex("45 0c 0d 03 be 9a"), hex("95 0c 95 0c 95 0c"))
        // Twitch v98 schedules the local removeHighlight callback in three places.
        // Set delay = 60000, then for a finite deadline use min(delay, endsAt - Date.now()).
        // Preserve clearTimeout, the per-pin timer map, and the original removal closure.
        // New pin: r10 = endsAt, r11 = delay. Retain the expired-pin branch.
        val pin = "auto_hide_chat_pin"
        val schedule = hex("94 02 d0 90 00 00 00 0a 02 97 00 c0 87 00 00 00 0a 00 3d 03 " +
            "48 0b 03 04 0f 00 44 09 0b 05 b4 6c 09 09 0b 26 0b 0a 09 bf 27 0b 00")
        replace(matchingFunction(schedule), pin, schedule,
            hex("3d 03 8c 0b 60 ea 00 00 b2 1d 0a 48 00 03 04 0f 00 44 02 00 05 b4 " +
                "6c 02 02 00 26 0a 0a 02 bf 07 0b 0a 10 0b 0a 97 00 bf 27 0b 00"))
        // Bootstrap: r14 = endsAt, r15 = delay. r13 already holds removeTimersRef.current.
        val bootstrap = hex("cf 7b 0e 03 bf 77 0e 00 3d 0b 48 0f 0b 21 0f 00 44 0d 0f 22 b4 " +
            "6c 0d 0d 0f 26 0f 0e 0d bf 27 0f 00 84 0e 0c c1 b2 44 0d 0a 04 47")
        replace(matchingFunction(bootstrap), pin, bootstrap,
            hex("3d 0b 8c 0f 60 ea 00 00 b2 1e 0e 48 00 0b 21 0f 00 45 02 00 22 b4 00 " +
                "6c 02 02 00 26 0e 0e 02 bf 07 0f 0e 10 0f 0e 84 0e 0c c1 b2"))
        // Pin update: save the same map in r11 before reusing r13 for delay.
        val updatePin = hex("cf 7b 0c 02 97 00 bf 75 0c 00 48 0d 09 05 0f 00 44 0b 0d 06 b4 " +
            "6c 0b 0b 0d 26 0d 0c 0b bf 27 0d 00 84 0c 0a c1 b2 44 0b 08 01 47")
        replace(matchingFunction(updatePin), pin, updatePin,
            hex("10 0b 0d 8c 0d 60 ea 00 00 b2 1d 0c 48 00 09 05 0f 00 44 02 00 06 b4 " +
                "6c 02 02 00 26 0c 0c 02 bf 07 0d 0c 10 0d 0c 84 0c 0a c1 b2"))
        // Lurk's RN chat wrapper sets these same two props. Apply only the timestamp option at their reads.
        val row = function("ChatMessageRowComponent")
        val show = instructions(row).single { it.propertyId() == stringId("showTimestamp") }
        check(show.bytes.size == 6)
        val showRegister = show.bytes[1]
        replaceAt(row, "chat_timestamps", show.offset, show.bytes,
            byteArrayOf(0x95.toByte(), showRegister, 0x95.toByte(), showRegister, 0x95.toByte(), showRegister))
        falseProperty("ChatMessageRowComponent", "hideTimestamp", "chat_timestamps")
        replace("useClipAutoAdvance", "autoplay_next_video_off", hex("44 0c 07 01 ${id8("enabled")}"), hex("96 0c 10 0c 0c"))
        // Use the existing detailed rendering of targeted IRC moderation events.
        // Keep the room-clear branch and the message ID / sender matching unchanged.
        replace("applyModeration", "deleted_messages", hex("3b 04 01 2a b0 53 04"), hex("95 04 95 04 b0 53 04"))
        replace("applyModeration", "deleted_messages", hex("3b 08 01 2b 91 07 ff 12 01 00"),
            hex("91 08 25 1b 01 00 96 07 96 07"))
        // useClaimableBonus, Hermes v98. Reuse the mount effect's memoization area.
        // Keep useEffect(t4, []) first. Then feed the existing useEffect at +0x219
        // with t9 (claimBonus) and [channelId, availableClaimID] in r21 and r18.
        // The callback runs after commit, when the mutation in environment slot 12 is ready.
        replace("useClaimableBonus", "channel_points",
            hex("5e 15 06 06 3d 12 48 17 12 0f 28 00 44 16 17 10 80 90 12 fc 23 6e 12 16 17 12 d3 0e 15 12 5e 15 06 06 5e 12 06 07 ae 1f 84 16 09 20 b7"),
            hex("84 15 09 20 b7 08 12 00 00 44 16 11 11 ef 6f 16 16 01 15 12 84 16 09 22 b7 08 12 02 00 58 12 0e 00 58 12 05 01 10 15 16 af 1d 00 00 00"))
        val enqueue = matchingFunction(hex("34 05 00 89 08 01 34 06 01 3b 09 06"))
        check(enqueue.name == "enqueue")
        returnUndefined(enqueue, "disable_analytics")
        val flush = matchingFunction(hex("34 03 00 93 00 93 0c 93 05 3b 01 03"))
        check(flush.name == "flush")
        returnUndefined(flush, "disable_analytics")
    }
    File(args[1]).writeText(bundle.manifest())
}
""")
    classpath = ":".join(map(str, sorted(compiler_lib.glob("*.jar"))))
    jar = work / "transform.jar"
    subprocess.run(["java", "-cp", classpath, "org.jetbrains.kotlin.cli.jvm.K2JVMCompiler",
        "-no-stdlib", "-no-reflect", "-classpath", classpath, "-d", str(jar),
        *map(str, sorted((root / "shared/hermes").glob("*.kt"))),
        str(twitch / "shared/Hermes.kt"), str(twitch / "clips/HermesInterface.kt"),
        str(work / "PatchException.kt"), str(work / "Generate.kt"), *map(str, sources)], check=True)
    subprocess.run(["java", "-cp", f"{jar}:{classpath}",
        "io.github.jordanwoodson.patches.twitch.shared.GenerateKt", str(bundle), str(work / "edits.json")], check=True)
    manifest = json.loads((work / "edits.json").read_text())

groups = {
    "channel_points": "CHANNEL_POINTS",
    "deleted_messages": "DELETED_MESSAGES",
    "hide_extensions": "EXTENSIONS",
    "hide_display_ads": "DISPLAY_ADS",
    "hide_clips": "CLIPS",
    "hide_tipping": "BITS",
    "hide_subscription_upsells": "SUBSCRIPTIONS",
    "disable_analytics": "ANALYTICS",
    "autoplay_next_video_off": "AUTOPLAY",
    "hide_mature_warning": "MATURE_WARNING",
    "chat_timestamps": "TIMESTAMPS",
    "auto_hide_chat_pin": "CHAT_PIN",
    **dict.fromkeys(("hide_sub_notices", "hide_watch_streaks", "hide_hype_train",
                     "hide_leaderboards", "hide_pinned_cheers"), "CHAT_HIGHLIGHTS"),
    **dict.fromkeys(("hide_share_button", "hide_cast_button", "hide_clip_button",
                     "hide_chat_mode_popup"), "PLAYER_BUTTONS"),
}
target = (
    Path(__file__).resolve().parents[1] /
    "app/src/main/java/io/github/nexalloy/revanced/twitch/TwitchHermesEdits.kt"
)
length = f"{bundle.stat().st_size:,}".replace(",", "_")
header = f'''package io.github.nexalloy.revanced.twitch

// Generated from Lurk's GPL-3.0 and NexAlloy Hermes transforms for the exact Twitch 32.2.0 bundle.
// Upstream revision: {UPSTREAM}.
internal const val TWITCH_HERMES_SIZE = {length}
internal const val TWITCH_HERMES_SHA256 = "{manifest['sourceSha256']}"

internal enum class TwitchHermesFeature {{
    ANALYTICS, AUTOPLAY, BITS, CHANNEL_POINTS, CHAT_HIGHLIGHTS, CHAT_PIN, CLIPS, DELETED_MESSAGES, DISPLAY_ADS, EXTENSIONS, MATURE_WARNING, PLAYER_BUTTONS, SUBSCRIPTIONS, TIMESTAMPS,
}}

internal data class TwitchHermesEdit(
    val feature: TwitchHermesFeature,
    val offset: Int,
    val original: String,
    val replacement: String,
)

internal val twitchHermesEdits = listOf(
'''
rows = []
for edit in manifest["edits"]:
    feature = groups[edit["key"]]
    rows.append(
        f'    TwitchHermesEdit(TwitchHermesFeature.{feature}, {edit["offset"]}, '
        f'"{edit["original"]}", "{edit["replacement"]}"),\n'
    )
target.write_text(header + "".join(rows) + ")\n")
