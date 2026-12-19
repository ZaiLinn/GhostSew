package io.github.nexalloy.morphe.youtube.misc.litho.rendernext

import app.morphe.extension.shared.patches.components.LithoFilterPatch
import io.github.nexalloy.PatchExecutor
import io.github.nexalloy.patch
import io.github.nexalloy.scopedHook

/**
 * Draws the elements that a Litho filter hides with Litho instead of RenderNext.
 *
 * RenderNext keeps the components of an element in its native code, so the Litho filters don't see them.
 * The app checks the bytes of each element of a list, such as the feed, to choose between RenderNext and Litho.
 * The extension runs the filters on the whole element, and gives the check no bytes if a filter hides it,
 * so the element is drawn with Litho and the filter hides it as any other element.
 */
internal val renderNextFilterPatch = patch {
    installRenderNext("element filtering") { hookRenderNextFilter() }
}

private fun PatchExecutor.hookRenderNextFilter() {
    val targets = ::renderNextFilterTargets.dexMethodList

    // 20.26 checks the bytes of the element.
    if (RenderNextEnablementCheckFingerprint.method.parameterTypes.firstOrNull() == ByteArray::class.java) {
        targets.single().hookMethod {
            before { param ->
                val bytes = param.args[0] as? ByteArray ?: return@before
                param.args[0] = LithoFilterPatch.getRenderNextElement(bytes)
            }
        }
        return
    }

    // Later versions check an input stream that the callers make from the bytes.
    val protoReaderMethod = ::renderNextProtoReaderMethod.method
    targets.forEach { caller ->
        caller.hookMethod(scopedHook(protoReaderMethod) {
            before { param ->
                val bytes = param.args[0] as? ByteArray ?: return@before
                if (innerDepth != 0 || param.args[1] != 0 || param.args[2] != bytes.size) return@before
                val replacement = LithoFilterPatch.getRenderNextElement(bytes)
                if (replacement !== bytes) {
                    param.args[0] = replacement
                    param.args[2] = replacement.size
                }
            }
        })
    }
}
