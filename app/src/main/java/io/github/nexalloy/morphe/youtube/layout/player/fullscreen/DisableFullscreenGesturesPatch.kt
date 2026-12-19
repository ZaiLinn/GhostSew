/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 *
 * Runtime port of the Morphe patcher patch of the same name
 * (morphe-patches/patches/src/main/kotlin/app/morphe/patches/youtube/layout/player/fullscreen/DisableFullscreenGesturesPatch.kt).
 *
 * The patcher injects blocks at several method instructions; this port reproduces each decision
 * at the method boundary. Version-gated branches fall back to no-op hooks when the matching
 * fingerprint does not resolve.
 */

package io.github.nexalloy.morphe.youtube.layout.player.fullscreen

import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import app.morphe.extension.youtube.patches.DisableFullscreenGesturesPatch
import io.github.nexalloy.morphe.shared.misc.settings.preference.PreferenceCategory
import io.github.nexalloy.morphe.shared.misc.settings.preference.SwitchPreference
import io.github.nexalloy.morphe.youtube.misc.playservice.VersionCheck
import io.github.nexalloy.morphe.youtube.misc.playservice.is_20_40_or_greater
import io.github.nexalloy.morphe.youtube.misc.playservice.is_20_51_or_greater
import io.github.nexalloy.morphe.youtube.misc.playservice.is_21_28_or_greater
import io.github.nexalloy.morphe.youtube.misc.playservice.is_21_30_or_greater
import io.github.nexalloy.morphe.youtube.misc.playservice.is_21_36_or_greater
import io.github.nexalloy.morphe.youtube.misc.settings.PreferenceScreen
import io.github.nexalloy.patch

val disableFullscreenGesturesPatch = patch(
    name = "Disable fullscreen gestures",
    description = "Disables specific fullscreen gestures: portrait swipe up, swipe down, and landscape swipe down.",
) {
    dependsOn(VersionCheck)

    PreferenceScreen.PLAYER.addPreferences(
        PreferenceCategory(
            "morphe_disable_fullscreen_gestures",
            preferences = setOf(
                SwitchPreference("morphe_disable_fullscreen_pulled_up_gesture"),
                SwitchPreference("morphe_disable_fullscreen_dragged_down_gesture"),
                SwitchPreference("morphe_disable_fullscreen_sliding_down_gesture"),
                SwitchPreference("morphe_disable_fullscreen_zoom_gesture"),
                SwitchPreference("morphe_restore_pinch_to_zoom", summary = true),
            ),
        ),
    )

    // 21.36+: pinch-to-zoom listener lifecycle and scale callbacks.
    if (is_21_36_or_greater) {
        VideoZoomScaleFingerprint.hookMethod {
            before { param ->
                DisableFullscreenGesturesPatch.onPinchScale(param.args[0] as ScaleGestureDetector)
            }
        }
        VideoZoomScaleEndFingerprint.hookMethod {
            before { param ->
                DisableFullscreenGesturesPatch.onPinchScaleEnd(param.args[0] as ScaleGestureDetector)
            }
        }

        ::youTubePlayerOverlaysLayoutConstructors.dexMethodList.forEach { constructor ->
            constructor.hookMethod {
                after { DisableFullscreenGesturesPatch.attachPlayerOverlay(it.thisObject as View) }
            }
        }

        YouTubePlayerViewOnLayoutFingerprint.hookMethod {
            after { DisableFullscreenGesturesPatch.onPlayerViewLayout(it.thisObject as View) }
        }
    }

    // Zoom listener start and raw touch events.
    VideoZoomScaleBeginFingerprint.hookMethod {
        before { param ->
            val detector = param.args[0] as ScaleGestureDetector
            if (DisableFullscreenGesturesPatch.disableZoomGestureBegin(detector)) {
                param.result = false
            }
        }
    }

    VideoZoomTouchFingerprint.hookMethod {
        after {
            DisableFullscreenGesturesPatch.onZoomTouchEvent(
                it.args[0] as View,
                it.args[1] as MotionEvent,
            )
        }
    }

    // Shorts pinch-to-zoom flag overrides.
    if (is_21_28_or_greater) {
        ShortsPinchToZoomFeatureFlagFingerprint.hookMethod {
            before { param ->
                param.result = DisableFullscreenGesturesPatch.enableShortsZoomGesture(false)
            }
        }
    }
    if (is_20_51_or_greater && !is_21_30_or_greater) {
        ShortsPinchToZoomLegacyFeatureFlagFingerprint.hookMethod {
            before { param ->
                param.result = DisableFullscreenGesturesPatch.enableShortsZoomGesture(false)
            }
        }
    }

    // Fullscreen drag gesture init: resolve the gesture name through the host type method and
    // cancel the gesture when the extension disables it.
    PlayerDragGestureInitFingerprint.hookMethod {
        before { param ->
            val gestureCode = param.args.lastOrNull() as? Int ?: return@before
            val gestureName = runCatching {
                ::playerDragGestureTypeMethod.method.invoke(null, gestureCode) as? String
            }.getOrNull() ?: return@before
            if (DisableFullscreenGesturesPatch.disableFullscreenGestures(gestureName)) {
                param.result = 0
            }
        }
    }

    // 20.40+: broken fullscreen zoom feature flag.
    if (is_20_40_or_greater) {
        FullscreenGestureZoomFingerprint.hookMethod {
            before { param ->
                param.result = DisableFullscreenGesturesPatch.disableBrokenFullscreenZoomFlag(false)
            }
        }
    }
}
