// Adapted from SysAdminDoc/HushPinterest (GPL-3.0): ui/BestVideoQualityPatch.kt
// and ui/ExperimentHookPatch.kt + extensions/pinterest/.../ui/Experiments.java.
// Pinterest caps the size a video is served at (720 in the player, 540 in the grid)
// unless the server experiment android_video_remove_track_selector_max_video_size
// puts the account in the enabled group (then up to 7680). HushPinterest answers
// that experiment lookup with "enabled"; here the single experiment group lookup
// is hooked at runtime and answers "enabled" for the video size experiment only.
package io.github.nexalloy.revanced.pinterest

import de.robv.android.xposed.XposedBridge
import io.github.nexalloy.hookMethod
import io.github.nexalloy.morphe.findMethodDirect
import io.github.nexalloy.patch
import java.util.concurrent.atomic.AtomicInteger

/** The experiment whose enabled group lifts Pinterest's video size cap. Verified in 14.45.0. */
internal const val PINTEREST_VIDEO_QUALITY_EXPERIMENT =
    "android_video_remove_track_selector_max_video_size"

/** The group Pinterest's own experiment checks treat as on. */
internal const val PINTEREST_VIDEO_QUALITY_ENABLED = "enabled"

/**
 * Pinterest's one experiment group lookup: the only method naming "_activated",
 * an instance (String, mode, boolean) String. Every experiment check reaches it
 * with the experiment's name first. Verified in 14.45.0.
 */
internal val pinterestVideoQualityExperimentLookup = findMethodDirect {
    findMethod { matcher {
        usingStrings("_activated")
        returnType("java.lang.String")
        paramCount(3)
    } }.filter { lookup ->
        lookup.paramTypeNames.firstOrNull() == "java.lang.String" &&
            lookup.paramTypeNames.lastOrNull() == "boolean"
    }.single()
}

val PinterestBestVideoQuality = patch(
    name = "Best video quality",
    description = "Plays videos at the largest size Pinterest has instead of capping them, " +
        "the way Pinterest already does for some accounts. Uses more data. Pinterest 14.45.0.",
) {
    check(installedVersionName == "14.45.0") {
        "Pinterest video quality bindings support 14.45.0 only"
    }
    val answered = AtomicInteger()
    ::pinterestVideoQualityExperimentLookup.method.hookMethod {
        before { param ->
            if (param.args[0] != PINTEREST_VIDEO_QUALITY_EXPERIMENT) return@before
            param.result = PINTEREST_VIDEO_QUALITY_ENABLED
            if (answered.incrementAndGet() <= 3) {
                XposedBridge.log("NexAlloy Pinterest: video size experiment answered enabled")
            }
        }
    }
    XposedBridge.log("NexAlloy Pinterest: best video quality hook installed")
}
