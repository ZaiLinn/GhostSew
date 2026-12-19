package io.github.nexalloy.morphe.youtube.misc.litho.rendernext

import android.graphics.Canvas
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.RenderNode
import android.graphics.drawable.Drawable
import android.text.Layout
import android.view.View
import app.morphe.extension.shared.patches.ElementHostsPatch
import app.morphe.extension.shared.patches.components.LithoFilterPatch
import io.github.nexalloy.PatchExecutor
import io.github.nexalloy.SkipTest
import io.github.nexalloy.hookMethod
import io.github.nexalloy.morphe.findMethodListDirect
import io.github.nexalloy.morphe.youtube.misc.playservice.VersionCheck
import io.github.nexalloy.morphe.youtube.misc.playservice.is_20_51_or_greater
import io.github.nexalloy.morphe.youtube.misc.playservice.is_21_13_or_greater
import io.github.nexalloy.morphe.youtube.misc.playservice.is_21_32_or_greater
import io.github.nexalloy.morphe.youtube.misc.playservice.is_21_43_or_greater
import io.github.nexalloy.patch
import io.github.nexalloy.scopedHook
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier

/**
 * Runtime port of the RenderNext support of upstream PR #6375.
 *
 * Upstream adds interfaces with accessors to the host classes while the app is patched. This module
 * hooks the app at runtime and cannot add methods to its classes, so the host classes, methods and
 * fields are resolved here and registered in [ElementHostsPatch.Hosts], which reads them with reflection.
 * Every part is registered on its own, so an app version that lacks one of them still works.
 */
internal val renderNextSupportPatch = patch(
    description = "Adds support for the elements that RenderNext draws.",
) {
    dependsOn(VersionCheck)

    registerLithoHosts()
    registerPaintUnits()
    hookNodeTreeProcessors()
    hookRenderNextFilter()
}

@get:SkipTest
private val paintUnitOwnerOnDrawMethods = findMethodListDirect {
    PaintUnitOwnerOnDrawFingerprint.matchAllOrNull()?.map { it.method } ?: emptyList()
}

@get:SkipTest
private val singlePaintUnitOwnerOnDrawMethods = findMethodListDirect {
    SinglePaintUnitOwnerOnDrawFingerprint.matchAllOrNull()?.map { it.method } ?: emptyList()
}

@get:SkipTest
private val paintUnitLayerGetPaintUnitsMethods = findMethodListDirect {
    PaintUnitLayerGetPaintUnitsFingerprint.matchAllOrNull()?.map { it.method } ?: emptyList()
}

@get:SkipTest
private val backgroundPaintUnitDrawMethods = findMethodListDirect {
    BackgroundPaintUnitDrawFingerprint.matchAllOrNull()?.map { it.method } ?: emptyList()
}

@get:SkipTest
private val textPaintUnitSetLayoutMethods = findMethodListDirect {
    TextPaintUnitSetLayoutFingerprint.matchAllOrNull()?.map { it.method } ?: emptyList()
}

@get:SkipTest
private val textPaintUnitGetTextMethods = findMethodListDirect {
    TextPaintUnitGetTextFingerprint.matchAllOrNull()?.map { it.method } ?: emptyList()
}

@get:SkipTest
private val imagePaintUnitDrawMethods = findMethodListDirect {
    ImagePaintUnitDrawFingerprint.matchAllOrNull()?.map { it.method } ?: emptyList()
}

@get:SkipTest
private val nodeTreeProcessorAttachMethods = findMethodListDirect {
    NodeTreeProcessorAttachFingerprint.matchAllOrNull()?.map { it.method } ?: emptyList()
}

private fun String.toJavaName(): String = removePrefix("L").removeSuffix(";").replace('/', '.')

private fun PatchExecutor.loadHostClass(name: String): Class<*>? =
    runCatching { classLoader.loadClass(name.toJavaName()) }.getOrNull()

/**
 * The first instance field of the class, or of its superclasses, that the predicate accepts.
 * A field of exactly [type] is preferred over a field that only is assignable to it.
 */
private fun Class<*>.instanceField(type: Class<*>, predicate: (Field) -> Boolean = { true }): Field? {
    val fields = generateSequence(this) { it.superclass }
        .takeWhile { it != Any::class.java }
        .flatMap { it.declaredFields.asSequence() }
        .filter { !Modifier.isStatic(it.modifiers) && predicate(it) }
        .toList()
    val field = fields.firstOrNull { it.type == type }
        ?: fields.firstOrNull { type.isAssignableFrom(it.type) }
    return field?.apply { isAccessible = true }
}

private fun Class<*>.declaredMethod(name: String, parameterCount: Int, predicate: (Method) -> Boolean): Method? =
    declaredMethods.firstOrNull {
        it.name == name && it.parameterCount == parameterCount && predicate(it)
    }?.apply { isAccessible = true }

private fun PatchExecutor.registerLithoHosts() {
    val hostClass = loadHostClass("Lcom/facebook/litho/ComponentHost;") ?: return
    val textContentClass = loadHostClass("Lcom/facebook/litho/TextContent;") ?: return

    ElementHostsPatch.Hosts.lithoHostClass = hostClass
    ElementHostsPatch.Hosts.lithoHostTextContentMethod = hostClass.methods.firstOrNull {
        it.name == "getTextContent" && it.parameterCount == 0 && textContentClass.isAssignableFrom(it.returnType)
    }?.apply { isAccessible = true }
    ElementHostsPatch.Hosts.textContentClass = textContentClass
    ElementHostsPatch.Hosts.textContentItemsMethod = textContentClass.methods.firstOrNull {
        it.name == "getTextItems" && it.parameterCount == 0 && List::class.java.isAssignableFrom(it.returnType)
    }?.apply { isAccessible = true }
}

private fun PatchExecutor.registerPaintUnits() {
    val paintUnitClass = loadHostClass(PAINT_UNIT_CLASS) ?: return
    val paintUnitOwnerClass = loadHostClass(PAINT_UNIT_OWNER_CLASS)

    ElementHostsPatch.Hosts.paintUnitClass = paintUnitClass
    ElementHostsPatch.Hosts.paintUnitOwnerClass = paintUnitOwnerClass
    ElementHostsPatch.Hosts.paintUnitDrawMethod = paintUnitClass.methods.firstOrNull {
        it.name == "draw" && it.parameterCount == 1 && it.parameterTypes[0] == Canvas::class.java
    }?.apply { isAccessible = true }
    ElementHostsPatch.Hosts.paintUnitBoundsMethod = paintUnitClass.methods.firstOrNull {
        it.parameterCount == 0 && (it.returnType == Rect::class.java || it.returnType == RectF::class.java)
    }?.apply { isAccessible = true }

    // The views that draw the paint units of an element.
    ::paintUnitOwnerOnDrawMethods.dexMethodList.forEach { dexMethod ->
        runCatching {
            val ownerClass = classLoader.loadClass(dexMethod.className.toJavaName())
            val field = ownerClass.instanceField(java.util.ArrayList::class.java) {
                List::class.java.isAssignableFrom(it.type)
            }
            if (field != null) {
                ElementHostsPatch.Hosts.ownerUnitsFields[ownerClass] = field
            }
        }
    }

    // Some node views draw a single paint unit of their own after their other paint units.
    if (is_20_51_or_greater) {
        ::singlePaintUnitOwnerOnDrawMethods.dexMethodList.forEach { dexMethod ->
            runCatching {
                val ownerClass = classLoader.loadClass(dexMethod.className.toJavaName())
                val field = ownerClass.instanceField(paintUnitClass)
                if (field != null) {
                    ElementHostsPatch.Hosts.ownerSingleUnitFields[ownerClass] = field
                }
            }
        }
    }

    // 21.43+ draws some paint units in layers.
    if (is_21_43_or_greater) {
        ::paintUnitLayerGetPaintUnitsMethods.dexMethodList.firstOrNull()?.let { dexMethod ->
            runCatching {
                val layerClass = classLoader.loadClass(dexMethod.className.toJavaName())
                val unitsMethod = layerClass.declaredMethod(dexMethod.name, 0) {
                    List::class.java.isAssignableFrom(it.returnType)
                } ?: return@runCatching
                ElementHostsPatch.Hosts.paintUnitLayerClass =
                    loadHostClass(PAINT_UNIT_LAYER_CLASS) ?: layerClass
                ElementHostsPatch.Hosts.layerUnitsMethod = unitsMethod
                ElementHostsPatch.Hosts.layerRenderNodeField =
                    layerClass.instanceField(RenderNode::class.java)
                ElementHostsPatch.Hosts.layerOwnerField = paintUnitOwnerClass?.let { owner ->
                    layerClass.instanceField(owner)
                }
            }
        }
    }

    // The paint unit that draws the background color of a node, such as the background of a card.
    ::backgroundPaintUnitDrawMethods.dexMethodList.forEach { dexMethod ->
        runCatching {
            val unitClass = classLoader.loadClass(dexMethod.className.toJavaName())
            val ownerField = paintUnitOwnerClass?.let { owner -> unitClass.instanceField(owner) }
            if (ownerField != null) {
                ElementHostsPatch.Hosts.backgroundPaintUnitClass = unitClass
                ElementHostsPatch.Hosts.backgroundOwnerField = ownerField
            }
        }
    }

    // The paint unit that draws a text with its layout.
    ::textPaintUnitSetLayoutMethods.dexMethodList.firstOrNull()?.let { dexMethod ->
        runCatching {
            val unitClass = classLoader.loadClass(dexMethod.className.toJavaName())
            val layoutField = unitClass.instanceField(Layout::class.java) ?: return@runCatching
            ElementHostsPatch.Hosts.textPaintUnitClass = unitClass
            ElementHostsPatch.Hosts.textLayoutField = layoutField
            ElementHostsPatch.Hosts.textRenderNodeField = unitClass.instanceField(RenderNode::class.java)
            if (is_21_32_or_greater) {
                ::textPaintUnitGetTextMethods.dexMethodList.firstOrNull()?.let { getText ->
                    ElementHostsPatch.Hosts.textGetTextMethod = unitClass.declaredMethod(getText.name, 0) {
                        CharSequence::class.java.isAssignableFrom(it.returnType)
                    }
                }
            }
        }
    }

    // The paint units that draw an image, such as a thumbnail, an avatar or an icon.
    ::imagePaintUnitDrawMethods.dexMethodList.forEach { dexMethod ->
        runCatching {
            val unitClass = classLoader.loadClass(dexMethod.className.toJavaName())
            val hasScaleType = unitClass.declaredFields.any {
                it.type.name == "android.widget.ImageView\$ScaleType"
            }
            if (!hasScaleType) return@runCatching
            val drawableField = unitClass.instanceField(Drawable::class.java) ?: return@runCatching
            ElementHostsPatch.Hosts.imageDrawableFields[unitClass] = drawableField
        }
    }
}

/**
 * RenderNext keeps the properties of an element in its native code, so the extension is told
 * which element a processor draws, which root view it draws it in, and which processor runs on a thread.
 */
private fun PatchExecutor.hookNodeTreeProcessors() {
    // The element of a processor is known only from 21.13.
    if (!is_21_13_or_greater) return
    val processorClass = loadHostClass(NODE_TREE_PROCESSOR_CLASS) ?: return
    val retainedState = loadHostClass(ELEMENTS_RETAINED_STATE_CLASS)

    val setElementMethods = processorClass.declaredMethods.filter { method ->
        !Modifier.isStatic(method.modifiers) &&
            method.returnType == Void.TYPE &&
            method.parameterTypes.isNotEmpty() &&
            method.parameterTypes[0] == ByteArray::class.java &&
            (retainedState == null || method.parameterTypes.last() == retainedState) &&
            (method.parameterCount == 2 ||
                (method.parameterCount == 4 &&
                    method.parameterTypes[1] == Int::class.javaPrimitiveType &&
                    method.parameterTypes[2] == Int::class.javaPrimitiveType))
    }
    setElementMethods.forEach { method ->
        runCatching {
            method.isAccessible = true
            method.hookMethod {
                before { param ->
                    val bytes = param.args[0] as? ByteArray ?: return@before
                    ElementHostsPatch.setProcessorElement(param.thisObject, bytes)
                }
            }
        }
    }

    val hookedNames = setElementMethods.map { it.name }.toMutableSet()

    // The root view that draws the element of the processor.
    ::nodeTreeProcessorAttachMethods.dexMethodList.forEach { dexMethod ->
        runCatching {
            val method = processorClass.declaredMethod(dexMethod.name, 1) { true } ?: return@runCatching
            hookedNames += method.name
            method.hookMethod {
                before { param ->
                    val view = param.args[0] as? View ?: return@before
                    ElementHostsPatch.setProcessorRootView(param.thisObject, view)
                }
            }
        }
    }

    // The processor that runs on a thread tells which element a text is of, as RenderNext
    // lays out the texts of an element from the native code of its processor.
    processorClass.declaredMethods.filter { method ->
        !Modifier.isStatic(method.modifiers) &&
            !Modifier.isAbstract(method.modifiers) &&
            !Modifier.isNative(method.modifiers) &&
            method.name !in hookedNames
    }.forEach { method ->
        runCatching {
            method.isAccessible = true
            method.hookMethod {
                before { param ->
                    param.thisObject?.let { ElementHostsPatch.setRunningProcessor(it) }
                }
            }
        }
    }
}

/**
 * Draws the elements that a Litho filter hides with Litho instead of RenderNext.
 *
 * RenderNext keeps the components of an element in its native code, so the Litho filters don't see them.
 * The app checks the bytes of each element of a list, such as the feed, to choose between RenderNext and Litho.
 * The extension runs the filters on the whole element, and gives the check no bytes if a filter hides it,
 * so the element is drawn with Litho and the filter hides it as any other element.
 */
private fun PatchExecutor.hookRenderNextFilter() {
    val enablementCheck = RenderNextEnablementCheckFingerprint.method

    // 20.26 checks the bytes of the element.
    if (enablementCheck.parameterTypes.firstOrNull() == ByteArray::class.java) {
        enablementCheck.hookMethod {
            before { param ->
                val bytes = param.args[0] as? ByteArray ?: return@before
                param.args[0] = LithoFilterPatch.getRenderNextElement(bytes)
            }
        }
        return
    }

    // Later versions check an input stream that the callers make from the bytes.
    val callers = ::renderNextEnablementCheckCallers.dexMethodList
    if (callers.isEmpty()) return
    val protoReaderMethod = ::renderNextProtoReaderMethod.method
    callers.forEach { caller ->
        caller.hookMethod(scopedHook(protoReaderMethod) {
            before { param ->
                val bytes = param.args[0] as? ByteArray ?: return@before
                val replacement = LithoFilterPatch.getRenderNextElement(bytes)
                if (replacement !== bytes) {
                    param.args[0] = replacement
                    param.args[1] = 0
                    param.args[2] = replacement.size
                }
            }
        })
    }
}
