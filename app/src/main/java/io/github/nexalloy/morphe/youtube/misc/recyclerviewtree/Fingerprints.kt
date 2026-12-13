package io.github.nexalloy.morphe.youtube.misc.recyclerviewtree

import io.github.nexalloy.RequireAppVersion
import io.github.nexalloy.morphe.AccessFlags
import io.github.nexalloy.morphe.Fingerprint
import io.github.nexalloy.morphe.Opcode
import io.github.nexalloy.morphe.OpcodesFilter
import io.github.nexalloy.morphe.findMethodDirect
import io.github.nexalloy.morphe.methodCall
import org.luckypray.dexkit.result.ClassData

@RequireAppVersion(maxVersion = "21.48.999")
internal object RecyclerViewTreeObserverFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.CONSTRUCTOR),
    filters = OpcodesFilter.opcodesToFilters(
        Opcode.CHECK_CAST,
        Opcode.NEW_INSTANCE,
        Opcode.INVOKE_DIRECT,
        Opcode.INVOKE_VIRTUAL,
        Opcode.NEW_INSTANCE,
    ),
    strings = listOf("LithoRVSLCBinder")
)

private val ClassData.isObject
    get() = this.descriptor.startsWith("L")

@get:RequireAppVersion(maxVersion = "21.48.999")
val RecyclerView_addOnScrollListener = findMethodDirect {
    RecyclerViewTreeObserverFingerprint().let { method ->
        val recyclerView = method.paramTypes[1]
        method.invokes.single {
            it.declaredClass == recyclerView && it.paramTypes.singleOrNull { clz -> clz.isObject } != null
        }
    }
}

@RequireAppVersion(minVersion = "21.49.000")
internal object RecyclerViewTreeObserver2149Fingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.CONSTRUCTOR),
    // The menu hook reads the RecyclerView from the second constructor argument.
    parameters = listOf("L", "Landroid/support/v7/widget/RecyclerView;") + List(11) { "L" } + listOf("I", "Z"),
    filters = listOf(
        methodCall(smali = "Landroid/support/v7/widget/RecyclerView;->getContext()Landroid/content/Context;"),
        methodCall(smali = "Landroid/support/v7/widget/RecyclerView;->getLayoutParams()Landroid/view/ViewGroup\$LayoutParams;")
    ),
    strings = listOf("LithoRVSLCBinder")
)
