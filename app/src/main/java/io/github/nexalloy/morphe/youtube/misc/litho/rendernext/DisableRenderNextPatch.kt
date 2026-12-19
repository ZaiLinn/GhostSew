package io.github.nexalloy.morphe.youtube.misc.litho.rendernext

import app.morphe.extension.youtube.patches.DisableRenderNextPatch
import de.robv.android.xposed.XC_MethodReplacement
import io.github.nexalloy.morphe.youtube.insertLiteralOverride
import io.github.nexalloy.morphe.youtube.misc.fix.imagegradient.fixImageGradientEdgesPatch
import io.github.nexalloy.morphe.youtube.misc.playservice.VersionCheck
import io.github.nexalloy.morphe.youtube.misc.playservice.is_20_29_or_greater
import io.github.nexalloy.morphe.youtube.misc.playservice.is_21_35_or_greater
import io.github.nexalloy.morphe.youtube.misc.playservice.is_21_46_or_greater
import io.github.nexalloy.morphe.youtube.misc.playservice.is_21_49_or_greater
import io.github.nexalloy.patch
import io.github.nexalloy.scopedHook

val disableRenderNextPatch = patch(
    description = "Disables RenderNext, so the app is rendered with Litho.",
) {

    dependsOn(
        VersionCheck,
        // Litho does not draw some images as RenderNext does.
        fixImageGradientEdgesPatch
    )

    // Do not provide ElementsServices to the section list, required to convert Litho components.
    insertLiteralOverride(45661418L)

    // Do not present elements with RenderNext, even if the server enables it.
    // An element is RenderNext if the enablement check of its proto
    // or the RenderNext field of its config is true.
    // The elements styled with CSS keep the check, as Litho cannot style them and they are
    // presented with RenderNext as the stock app does. The other elements are checked as an empty
    // element, so they are never RenderNext. Some versions, such as 20.51 and 21.45, pass the bytes
    // of the element to the check, the others a proto reader created from the bytes.
    val enablementCheckMethod = RenderNextEnablementCheckFingerprint.method
    if (enablementCheckMethod.parameterTypes.firstOrNull() == ByteArray::class.java) {
        RenderNextEnablementCheckFingerprint.hookMethod {
            before { param ->
                param.args[0] = DisableRenderNextPatch.getRenderNextCheckElement(param.args[0] as? ByteArray)
            }
        }
    } else {
        val callers = ::renderNextEnablementCheckCallers.dexMethodList
        if (callers.isNotEmpty()) {
            val protoReaderMethod = ::renderNextProtoReaderMethod.method
            callers.forEach { caller ->
                caller.hookMethod(scopedHook(protoReaderMethod) {
                    before { param ->
                        val bytes = param.args[0] as? ByteArray ?: return@before
                        val replacement = DisableRenderNextPatch.getRenderNextCheckElement(bytes) ?: return@before
                        if (replacement !== bytes) {
                            param.args[0] = replacement
                            param.args[1] = 0
                            param.args[2] = replacement.size
                        }
                    }
                })
            }
        } else {
            RenderNextEnablementCheckFingerprint.hookMethod(XC_MethodReplacement.returnConstant(false))
        }
    }

    val configParentField = ::RenderNextConfigParentField.field
    val configField = ::RenderNextConfigField.field
    ::RenderNextConfigFieldReadFingerprint.dexMethodList.forEach {
        it.hookMethod {
            before { param ->
                val element = param.args[0] ?: return@before
                val config = configParentField.get(element) ?: return@before
                val renderNext = configField.getBoolean(config)
                // Keep the config field true only for the elements styled with CSS.
                val keep = DisableRenderNextPatch.isRenderNextConfigEnabled(renderNext, element)
                if (keep != renderNext) configField.setBoolean(config, keep)
            }
        }
    }

    if (is_20_29_or_greater && !is_21_49_or_greater) {
        // Do not convert Litho components to RenderNext.
        RenderNextTemplateCheckFingerprint.hookMethod(XC_MethodReplacement.returnConstant(false))
    }

    if (is_21_35_or_greater) {
        // Do not open Home with the page fragment, which renders the whole page with RenderNext.
        PageFragmentRouteFingerprint.hookMethod(scopedHook(::pageFragmentRouteFlagMethod.method) {
            after {
                if (it.args[0] == 1073830434) it.result = false
            }
        })
    }

    if (is_21_46_or_greater) {
        // Do not send the Elements runtime metadata with the requests. With it, the server sends
        // elements materialized by the app from a component template, which can style them with
        // CSS that Litho cannot style.
        insertLiteralOverride(45864244L, false)
    }
}
