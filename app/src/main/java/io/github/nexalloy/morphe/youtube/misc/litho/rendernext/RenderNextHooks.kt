package io.github.nexalloy.morphe.youtube.misc.litho.rendernext

import android.graphics.Canvas
import android.graphics.Paint
import android.view.MotionEvent
import android.view.ViewGroup
import app.morphe.extension.shared.patches.ElementHostsPatch
import app.morphe.extension.shared.patches.components.ContextInterface
import io.github.nexalloy.PatchExecutor
import io.github.nexalloy.SkipTest
import io.github.nexalloy.hookMethod
import io.github.nexalloy.morphe.findMethodListDirect
import io.github.nexalloy.morphe.youtube.misc.playservice.is_20_51_or_greater
import io.github.nexalloy.morphe.youtube.misc.playservice.is_21_13_or_greater
import io.github.nexalloy.scopedHook

/**
 * Runtime equivalents of the RenderNext hook helpers of upstream PR #6375.
 *
 * Upstream injects a call to a static method of an extension class into the app while it is patched.
 * This module hooks the app at runtime and calls the extension method from the hook instead.
 * Each helper does nothing if the app version has no matching methods.
 */

@get:SkipTest
private val paintUnitOwnerLayoutMethods = findMethodListDirect {
    PaintUnitOwnerLayoutFingerprint.matchAllOrNull()?.map { it.method } ?: emptyList()
}

@get:SkipTest
private val paintUnitOwnerTouchMethods = findMethodListDirect {
    PaintUnitOwnerTouchFingerprint.matchAllOrNull()?.map { it.method } ?: emptyList()
}

@get:SkipTest
private val renderNextStyledTextMethods = findMethodListDirect {
    RenderNextStyledTextFingerprint.matchAllOrNull()?.map { it.method } ?: emptyList()
}

@get:SkipTest
private val backgroundPaintUnitDrawMethods = findMethodListDirect {
    BackgroundPaintUnitDrawFingerprint.matchAllOrNull()?.map { it.method } ?: emptyList()
}

@get:SkipTest
private val imagePaintUnitDrawMethods = findMethodListDirect {
    ImagePaintUnitDrawFingerprint.matchAllOrNull()?.map { it.method } ?: emptyList()
}

/**
 * Calls the action with a RenderNext view group, the root view of an element or a node view group in it,
 * once it has laid out its children.
 */
internal fun PatchExecutor.hookRenderNextLayout(action: (ViewGroup) -> Unit) {
    ::paintUnitOwnerLayoutMethods.dexMethodList.forEach { dexMethod ->
        runCatching {
            dexMethod.hookMethod {
                after { param ->
                    (param.thisObject as? ViewGroup)?.let(action)
                }
            }
        }
    }
}

/**
 * Calls the action with the touches of the RenderNext view groups, before they are given to their children.
 * The view groups dispatch their touches themselves since 20.51.
 *
 * @return If the touch was handled and must not be given to the children.
 */
internal fun PatchExecutor.hookRenderNextTouch(action: (ViewGroup, MotionEvent) -> Boolean) {
    // Before 20.51 the view groups don't dispatch their touches themselves.
    if (!is_20_51_or_greater) return

    ::paintUnitOwnerTouchMethods.dexMethodList.forEach { dexMethod ->
        runCatching {
            dexMethod.hookMethod {
                before { param ->
                    val view = param.thisObject as? ViewGroup ?: return@before
                    val event = param.args.firstOrNull() as? MotionEvent ?: return@before
                    if (action(view, event)) {
                        param.result = true
                    }
                }
            }
        }
    }
}

/**
 * Hooks the background colors that RenderNext draws, like the Litho drawable color hook does for Litho.
 * The color is hooked every time it is drawn, so a view is invalidated to choose its colors again.
 *
 * @param action Takes the background paint unit and its color, and returns the color to draw.
 */
internal fun PatchExecutor.hookRenderNextBackgroundColor(action: (Any, Int) -> Int) {
    val setColor = runCatching {
        Paint::class.java.getDeclaredMethod("setColor", Int::class.javaPrimitiveType)
    }.getOrNull() ?: return

    ::backgroundPaintUnitDrawMethods.dexMethodList.forEach { dexMethod ->
        runCatching {
            dexMethod.hookMethod(scopedHook(setColor) {
                before { param ->
                    val unit = outerParam.thisObject ?: return@before
                    val color = param.args.firstOrNull() as? Int ?: return@before
                    param.args[0] = action(unit, color)
                }
            })
        }
    }
}

/**
 * Hooks the images that RenderNext draws.
 *
 * @param action Takes the image paint unit and the canvas, and returns if RenderNext must not draw the image.
 */
internal fun PatchExecutor.hookRenderNextImageDraw(action: (Any, Canvas) -> Boolean) {
    ::imagePaintUnitDrawMethods.dexMethodList.forEach { dexMethod ->
        runCatching {
            dexMethod.hookMethod {
                before { param ->
                    val unit = param.thisObject ?: return@before
                    val canvas = param.args.firstOrNull() as? Canvas ?: return@before
                    if (action(unit, canvas)) {
                        // The image is not drawn.
                        param.result = null
                    }
                }
            }
        }
    }
}

/**
 * Hooks the texts that RenderNext lays out, like the Litho spannable string hook does for Litho.
 * The action gets the context of the whole element, see [ElementHostsPatch.getRunningProcessorContext],
 * and is not called for a text without one.
 */
internal fun PatchExecutor.hookRenderNextSpannableString(
    action: (ContextInterface, CharSequence) -> CharSequence,
) {
    // The element of a processor is known only from 21.13.
    if (!is_21_13_or_greater) return

    ::renderNextStyledTextMethods.dexMethodList.forEach { dexMethod ->
        runCatching {
            dexMethod.hookMethod {
                after { param ->
                    val context = ElementHostsPatch.getRunningProcessorContext() ?: return@after
                    val text = param.result as? CharSequence ?: return@after
                    param.result = action(context, text)
                }
            }
        }
    }
}
