/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/4494
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 *
 * Runtime port of the Morphe patcher patch of the same name
 * (morphe-patches/patches/src/main/kotlin/app/morphe/patches/youtube/interaction/seekbar/CustomSeekbarThumbPatch.kt).
 *
 * The patcher patch replaces the call that draws the seekbar thumb circle with the extension,
 * and passes the seekbar view at the start of onDraw. A runtime hook cannot replace a single
 * instruction, so the thumb call is identified by its paint instead: the thumb circle is the
 * only circle of onDraw that is drawn with a Paint copied in the same onDraw execution
 * (YouTube 21.45.82: `jta.onDraw`, the thumb paint is `this.q`, the chapter marker circles
 * use the persistent paint `this.c.s`). The Paint and Canvas hooks are scoped to onDraw.
 */

package io.github.nexalloy.morphe.youtube.interaction.seekbar

import android.graphics.Canvas
import android.graphics.Paint
import android.view.View
import app.morphe.extension.youtube.patches.CustomSeekbarThumbPatch
import app.morphe.extension.youtube.settings.Settings
import io.github.nexalloy.IHookCallback
import io.github.nexalloy.SwitchableHookGroup
import io.github.nexalloy.addHook
import io.github.nexalloy.watchHookSettings
import io.github.nexalloy.morphe.setExtensionIsPatchIncluded
import io.github.nexalloy.morphe.shared.misc.settings.preference.ListPreference
import io.github.nexalloy.morphe.shared.misc.settings.preference.NonInteractivePreference
import io.github.nexalloy.morphe.shared.misc.settings.preference.SwitchPreference
import io.github.nexalloy.morphe.shared.misc.settings.preference.noTitleUnsortedPreferenceCategory
import app.morphe.extension.youtube.settings.preference.CustomSeekbarThumbPreference
import io.github.nexalloy.morphe.youtube.layout.sponsorblock.seekbarOnDrawFingerprint
import io.github.nexalloy.morphe.youtube.misc.settings.PreferenceScreen
import io.github.nexalloy.patch

/** Per-thread state, reused between draws. A nested draw sees only its own paint copies. */
internal class SeekbarDrawScope<T : Any> {
    private val copies = ArrayList<T>(2)
    private var start = -1
    private val previous = ArrayList<Int>()
    var drawingThumb = false

    fun enter() {
        if (start >= 0) previous.add(start)
        start = copies.size
    }

    fun record(paint: T) {
        if (start >= 0) copies.add(paint)
    }

    fun matches(paint: Any?): Boolean {
        if (start < 0 || drawingThumb) return false
        for (i in start until copies.size) if (copies[i] === paint) return true
        return false
    }

    fun exit() {
        if (start < 0) return
        while (copies.size > start) copies.removeAt(copies.lastIndex)
        start = if (previous.isEmpty()) -1 else previous.removeAt(previous.lastIndex)
    }
}

val customSeekbarThumbPatch = patch(
    name = "Custom seekbar thumb",
    description = "Adds an option to customize the seekbar thumb with a custom image or animated GIF.",
) {
    PreferenceScreen.SEEKBAR.addPreferences(
        noTitleUnsortedPreferenceCategory(
            SwitchPreference("morphe_custom_seekbar_thumb", summary = true),
            NonInteractivePreference(
                key = "morphe_custom_seekbar_thumb_file",
                tag = CustomSeekbarThumbPreference::class.java,
                selectable = true
            ),
            ListPreference("morphe_custom_seekbar_thumb_scale_type")
        )
    )

    setExtensionIsPatchIncluded(CustomSeekbarThumbPatch::class.java)

    // Replaces the call that draws the thumb circle. The extension draws the thumb,
    // or falls back to drawing the circle itself, which is let through while it runs.
    // Hardware accelerated drawing dispatches to the RecordingCanvas override,
    // so both implementations are hooked.
    val drawCircleMembers = listOfNotNull(
        Canvas::class.java.getDeclaredMethod(
            "drawCircle",
            Float::class.javaPrimitiveType,
            Float::class.javaPrimitiveType,
            Float::class.javaPrimitiveType,
            Paint::class.java
        ),
        runCatching {
            Class.forName("android.graphics.RecordingCanvas").getDeclaredMethod(
                "drawCircle",
                Float::class.javaPrimitiveType,
                Float::class.javaPrimitiveType,
                Float::class.javaPrimitiveType,
                Paint::class.java
            )
        }.getOrNull()
    )
    val onDraw = ::seekbarOnDrawFingerprint.method
    val copyPaint = Paint::class.java.getConstructor(Paint::class.java)
    val hooks = SwitchableHookGroup {
        val scopes = ThreadLocal<SeekbarDrawScope<Paint>>()
        val drawThumb: IHookCallback = draw@{ param ->
            val scope = scopes.get() ?: return@draw
            if (!scope.matches(param.args[3])) return@draw
            scope.drawingThumb = true
            try {
                CustomSeekbarThumbPatch.drawCircle(
                    param.thisObject as Canvas,
                    param.args[0] as Float,
                    param.args[1] as Float,
                    param.args[2] as Float,
                    param.args[3] as Paint
                )
            } finally {
                scope.drawingThumb = false
            }
            // Skip the original circle, it is either replaced by the thumb or drawn by the extension.
            param.result = null
        }

        addHook(copyPaint) {
            after { scopes.get()?.record(it.thisObject as Paint) }
        }
        for (method in drawCircleMembers) addHook(method) { before(drawThumb) }
        addHook(onDraw) {
            before {
                val scope = scopes.get() ?: SeekbarDrawScope<Paint>().also(scopes::set)
                scope.enter()
                CustomSeekbarThumbPatch.setSeekbarView(it.thisObject as View)
            }
            after { scopes.get()?.exit() }
        }
    }
    watchHookSettings("Custom seekbar thumb", Settings.CUSTOM_SEEKBAR_THUMB) {
        hooks.setEnabled(Settings.CUSTOM_SEEKBAR_THUMB.get())
    }
}
