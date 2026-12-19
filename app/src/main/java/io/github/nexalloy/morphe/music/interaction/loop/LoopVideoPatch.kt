package io.github.nexalloy.morphe.music.interaction.loop

import android.graphics.Canvas
import android.graphics.Rect
import android.view.MotionEvent
import android.view.View
import app.morphe.extension.music.patches.LoopVideoPatch
import app.morphe.extension.music.settings.Settings
import io.github.nexalloy.SwitchableHookGroup
import io.github.nexalloy.addHook
import io.github.nexalloy.watchHookSettings
import io.github.nexalloy.morphe.music.video.information.musicVideoIdHook
import io.github.nexalloy.morphe.music.video.information.musicVideoInformationPatch
import io.github.nexalloy.morphe.music.video.information.musicVideoTimeHook
import io.github.nexalloy.morphe.music.misc.settings.PreferenceScreen
import io.github.nexalloy.morphe.shared.misc.settings.preference.SwitchPreference
import io.github.nexalloy.patch

/** A-B loop keeps its live switch, but installs no draw/touch/seek hooks while disabled. */
val loopVideoPatch = patch(
    name = "A-B loop",
    description = "Adds an option to loop part of a song by long-pressing the seekbar " +
            "to set the loop start and end.",
) {
    dependsOn(musicVideoInformationPatch)

    PreferenceScreen.PLAYER.addPreferences(
        SwitchPreference("morphe_music_ab_loop", summary = true),
    )

    // These observers share the existing video-information hooks. Keep them live
    // so track changes remain visible when the feature is switched on again.
    musicVideoIdHook(LoopVideoPatch::videoIdChanged)
    musicVideoTimeHook(LoopVideoPatch::videoTimeChanged)

    // DexKit closes after startup: resolve members now, then only install/remove
    // callbacks on a setting change. No discovery takes place on the settings UI thread.
    val seekTo = MedialibPlayerSeekToFingerprint.method
    val scrubPosition = TimeBarSetScrubPositionFingerprint.method
    val draw = TimeBarDrawFingerprint.method
    val formatter = ::timeLabelFormatter.method
    val rect = ::timeBarSeekbarRectField.field.apply { isAccessible = true }
    val timeBarClass = classLoader.loadClass(
        TIME_BAR_CLASS.removePrefix("L").removeSuffix(";").replace('/', '.')
    )
    val touch = runCatching {
        timeBarClass.superclass?.getMethod("onTouchEvent", MotionEvent::class.java)
    }.getOrNull()

    val drawDepth = ThreadLocal.withInitial { 0 }
    val scopeKey = "nexalloy_ab_loop_draw"
    val hooks = SwitchableHookGroup(onDisabled = LoopVideoPatch::onDisabled) {
        addHook(seekTo) {
            before { it.args[0] = LoopVideoPatch.clampSeekPosition(it.args[0] as Long) }
        }
        addHook(scrubPosition) {
            before { it.args[0] = LoopVideoPatch.clampSeekX(it.args[0] as Float) }
        }
        // A single draw callback tracks the formatter scope and draws the markers.
        // Both this hook and the scoped formatter disappear when A-B loop is off.
        addHook(draw) {
            before {
                if (Settings.AB_LOOP.get()) {
                    drawDepth.set((drawDepth.get() ?: 0) + 1)
                    it.setObjectExtra(scopeKey, true)
                }
            }
            after {
                if (it.getObjectExtra(scopeKey) != true) return@after
                try {
                    if (!it.hasThrowable() && Settings.AB_LOOP.get()) {
                        val bounds = rect.get(it.thisObject) as? Rect ?: return@after
                        LoopVideoPatch.drawLoopMarkers(it.args[0] as Canvas, bounds)
                    }
                } finally {
                    val remaining = (drawDepth.get() ?: 0) - 1
                    if (remaining == 0) drawDepth.remove() else drawDepth.set(remaining)
                }
            }
        }
        addHook(formatter) {
            after {
                if ((drawDepth.get() ?: 0) == 0 || !Settings.AB_LOOP.get() || it.hasThrowable()) return@after
                val formatted = it.result?.toString() ?: return@after
                it.result = if ((it.args[0] as Long) < 0) {
                    LoopVideoPatch.formatRemainingTime(formatted)
                } else {
                    LoopVideoPatch.formatElapsedTime(formatted)
                }
            }
        }
        if (touch != null) addHook(touch) {
            before {
                if (Settings.AB_LOOP.get() && timeBarClass.isInstance(it.thisObject)) {
                    LoopVideoPatch.onTouchEvent(it.thisObject as View, it.args[0] as MotionEvent)
                }
            }
        }
    }
    watchHookSettings("A-B loop", Settings.AB_LOOP) {
        hooks.setEnabled(Settings.AB_LOOP.get())
    }
}
