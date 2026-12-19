 /*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3592
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package io.github.nexalloy.morphe.youtube.interaction.copytext

import io.github.nexalloy.morphe.youtube.misc.litho.rendernext.renderNextSupportPatch
import io.github.nexalloy.morphe.youtube.misc.litho.rendernext.installRenderNext
import io.github.nexalloy.morphe.youtube.misc.litho.rendernext.hookRenderNextTouch
import android.view.MotionEvent
import app.morphe.extension.youtube.patches.CopyTextPatch
import app.morphe.extension.youtube.settings.Settings
import android.view.ViewGroup
import io.github.nexalloy.morphe.shared.misc.settings.preference.SwitchPreference
import io.github.nexalloy.morphe.shared.misc.textcomponent.hookLithoSpannableString
import io.github.nexalloy.morphe.shared.misc.textcomponent.lithoSpannableStringPatch
import io.github.nexalloy.morphe.youtube.misc.settings.PreferenceScreen
import io.github.nexalloy.morphe.youtube.video.information.VideoInformationPatch
import io.github.nexalloy.patch

val copyTextPatch = patch(
    name = "Copy text",
    description = "Adds options to copy the video title and comments by tapping and holding them."
) {
    PreferenceScreen.GENERAL.addPreferences(
        SwitchPreference("morphe_copy_video_title", summary = true),
        SwitchPreference("morphe_copy_comments", summary = true),
        SwitchPreference("morphe_copy_select_text", summary = true)
    )

    // All three settings declare rebootApp = true and are cached in static final fields in CopyTextPatch.java.
    if (!Settings.COPY_VIDEO_TITLE.get() &&
        !Settings.COPY_COMMENTS.get() &&
        !Settings.COPY_SELECT_TEXT.get()
    ) {
        return@patch
    }

    dependsOn(lithoSpannableStringPatch, VideoInformationPatch, renderNextSupportPatch)

    // The shown texts are recognized by the path of their component,
    // and the title can be auto-translated, so it is taken from the text that is drawn.
    hookLithoSpannableString(CopyTextPatch::onLithoTextLoaded)

    // The texts are drawn by Litho and have no view of their own,
    // so the host that draws them is found by its text when touched.
    ComponentHostDispatchTouchEventFingerprint.hookMethod {
        before {
            val event = it.args[0] as? MotionEvent ?: return@before
            if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                CopyTextPatch.onComponentHostTouch(it.thisObject as ViewGroup, event)
            }
        }
    }

    installRenderNext("CopyTextPatch") { hookRenderNextTouch(CopyTextPatch::onRenderNextTouch) }
}
