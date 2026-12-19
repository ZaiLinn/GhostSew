package io.github.nexalloy.morphe.youtube.misc.litho.rendernext

import android.text.Layout
import app.morphe.extension.shared.patches.LithoRelayoutPatch
import io.github.nexalloy.morphe.shared.misc.litho.relayout.lithoRelayoutPatch
import io.github.nexalloy.morphe.youtube.misc.playservice.is_21_13_or_greater
import io.github.nexalloy.patch

internal val renderNextTextPatch = patch(
    description = "Refreshes asynchronously updated RenderNext text when laid out and drawn.",
) {
    dependsOn(renderNextSupportPatch, lithoRelayoutPatch)
    if (!is_21_13_or_greater) return@patch
    installRenderNext("text layout") {
        TextPaintUnitSetLayoutFingerprint.hookMethod {
            before {
                // The layout is the last parameter.
                it.args[it.args.lastIndex] = LithoRelayoutPatch.onRenderNextTextLayoutSet(it.args.last() as Layout?)
            }
        }

        // An element can be laid out before it's shown, and its title fetched meanwhile,
        // so a placeholder is checked again when it's drawn.
        ::textPaintUnitDraw.hookMethod {
            before { LithoRelayoutPatch.onRenderNextTextDrawn(it.thisObject) }
        }
    }
}
