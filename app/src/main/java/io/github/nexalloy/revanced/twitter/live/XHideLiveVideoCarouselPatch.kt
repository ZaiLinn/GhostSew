package io.github.nexalloy.revanced.twitter.live

import de.robv.android.xposed.XposedBridge
import io.github.nexalloy.hookMethod
import java.util.concurrent.atomic.AtomicBoolean
import io.github.nexalloy.MethodHookParam
import io.github.nexalloy.patch
import io.github.nexalloy.requireHookable

/**
 * The video carousel uses this feature switch. The Home live/Spaces pill has a
 * separate Compose renderer and must also be suppressed.
 */
private const val VIDEO_CAROUSEL_FLAG = "x_android_timeline_video_carousel_enabled"

private fun overrideCarouselFlag(param: MethodHookParam) {
    if (param.args[0] == VIDEO_CAROUSEL_FLAG) param.result = false
}

/**
 * Keep the existing carousel hooks for older hosts. The additional hook suppresses
 * the complete Home live bar composable, including its layout, and never hooks the
 * actual broadcast player or the user's joined Space controls.
 */
val XHideLiveVideoCarousel = patch(
    name = "Hide live video carousel",
    description = "Removes the Home live/Spaces banner and live video carousel.",
) {
    val switches = listOf(
        XFeatureSwitchesGetBooleanFingerprint.method.requireHookable(),
        XFeatureSwitchesPeekBooleanFingerprint.method.requireHookable(),
    )
    for (method in switches) method.hookMethod {
        before { overrideCarouselFlag(it) }
    }
    val banner = XHomeLiveBannerFingerprint.memberOrNull
    if (banner != null) {
        val seen = AtomicBoolean()
        banner.hookMethod {
            before {
                if (seen.compareAndSet(false, true)) {
                    XposedBridge.log("NexAlloy X: suppressed Home live/Spaces banner")
                }
                it.result = null
            }
        }
        XposedBridge.log("NexAlloy X: Home live banner hook: $banner")
    } else {
        XposedBridge.log("NexAlloy X: Home live banner renderer unavailable; carousel hooks retained")
    }
}
