/*
 * Runtime port of HushPinterest's DownloadBoardPatch.kt (GPL-3.0-only,
 * https://github.com/SysAdminDoc/HushPinterest, patches/.../actions/DownloadBoardPatch.kt)
 * and of browzomje-patches' DownloadBoardPatch.kt, BoardMenuDecorator.java and
 * BoardMenuRowFactory.java (GPL-3.0), translated from build-time bytecode
 * injection to runtime Xposed hooks.
 *
 * The 14.45.0 bindings below were verified against the shipped base APK:
 *  - the board menu builder is the static dy0.b.a(List, Function1, ...) returning
 *    the option group t93.x, whose constructor and getters keep
 *    (label, List, Function1);
 *  - the row class keeps getIndex() and the "%1$s" title substitution
 *    HushPinterest's patch used through the generic_plain_text resource;
 *  - the handler lambda captures the board screen, whose board model field
 *    holds the board shown, so the board is found by a bounded object-graph
 *    search from the handler instead of an injected call-site capture.
 */
package io.github.nexalloy.revanced.pinterest

import de.robv.android.xposed.XposedBridge
import io.github.nexalloy.PatchExecutor
import io.github.nexalloy.hookMethod
import io.github.nexalloy.patch
import java.lang.reflect.InvocationHandler
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.lang.reflect.Proxy

val PinterestDownloadBoard = patch(
    name = "Download board",
    description = "Adds a Download board row to a board's own options menu. It saves every pin Pinterest has loaded for that board so far, up to 500, into a per-board album folder. Ported from HushPinterest and browzomje-patches. Pinterest 14.45.0 only.",
) {
    check(installedVersionName == "14.45.0") {
        "Pinterest board menu bindings support 14.45.0 only"
    }
    val installed = runCatching {
        installBoardDownloadHooks()
    }.onFailure {
        XposedBridge.log("NexAlloy Pinterest: Download board skipped (${it.javaClass.simpleName})")
    }.isSuccess
    if (installed) XposedBridge.log("NexAlloy Pinterest: Download board hooks installed")
}

private fun PatchExecutor.installBoardDownloadHooks() {
    check(PinGridModels.ensure(classLoader)) { "Pinterest pin model bindings unavailable" }
    BoardDownloadStore.bind(appContext)
    // Keep the pins of every batch the feed installs, grouped by the board each pin names.
    // The same anchors PinterestHideAds filters; the ads patch has already replaced the list
    // when it runs first, so promoted pins never reach the board capture.
    ::pinterestFeedSetter.method.hookMethod {
        after { param -> BoardDownloadStore.record(param.args[0] as? List<*> ?: return@after) }
    }
    ::pinterestDynamicFeedConstructor.constructor.hookMethod {
        after { param -> BoardDownloadStore.record(param.args[2] as? List<*> ?: return@after) }
    }

    // The board options menu model, its builder, and the row to clone, by shape.
    val groupType = classLoader.loadClass("t93.x")
    val builderType = classLoader.loadClass("dy0.b")
    val function1 = classLoader.loadClass("kotlin.jvm.functions.Function1")
    val groupInit = groupType.declaredConstructors.single {
        it.parameterTypes.size == 3 && it.parameterTypes[1] == List::class.java && it.parameterTypes[2] == function1
    }.apply { isAccessible = true }
    val labelGetter = groupType.declaredMethods.single {
        it.parameterTypes.isEmpty() && it.returnType == groupInit.parameterTypes[0]
    }.apply { isAccessible = true }
    val itemsGetter = groupType.declaredMethods.single {
        it.parameterTypes.isEmpty() && it.returnType == List::class.java
    }.apply { isAccessible = true }
    val handlerGetter = groupType.declaredMethods.single {
        it.parameterTypes.isEmpty() && it.returnType == function1
    }.apply { isAccessible = true }
    val builder = builderType.declaredMethods.single {
        Modifier.isStatic(it.modifiers) && it.parameterTypes.size >= 2 &&
            it.parameterTypes[0] == List::class.java && it.parameterTypes[1] == function1 &&
            it.returnType == groupType
    }
    // Pinterest's own "%1$s" string, so a row titled with it shows exactly its substitution.
    val titleRes = appContext.resources.getIdentifier("generic_plain_text", "string", "com.pinterest")
    check(titleRes != 0 && appContext.getString(titleRes) == "%1\$s") { "Pinterest generic_plain_text resource missing" }
    val unit = runCatching {
        val type = classLoader.loadClass("kotlin.Unit")
        type.declaredFields.single { it.type == type && Modifier.isStatic(it.modifiers) }.get(null)
    }.getOrNull()

    /**
     * The menu the builder returned, or a copy with one Download board row at the end whose
     * handler takes its own index and passes every other one to Pinterest's handler unchanged.
     * Ported from browzomje's BoardMenuDecorator and HushPinterest's BoardDownloads.menu.
     * Never null: any failure answers the menu Pinterest built.
     */
    fun decorate(menu: Any, handler: Any): Any = runCatching {
        val board = PinGridModels.findBoardModel(handler)
        val boardId = if (PinGridModels.isBoard(board)) PinGridModels.boardId(board as Any) else null
        if (boardId == null) return menu
        val items = itemsGetter.invoke(menu) as? List<*> ?: return menu
        if (items.isEmpty()) return menu
        val delegate = handlerGetter.invoke(menu) ?: return menu
        val chinese = appContext.resources.configuration.locales[0].language == "zh"
        val label = if (chinese) "下载整个画板" else "Download board"
        val index = items.size
        val row = cloneBoardRow(items.first()!!, titleRes, index, label) ?: return menu
        val rows = ArrayList<Any>(items.size + 1)
        items.forEach { rows.add(it as Any) }
        rows.add(row)
        groupInit.newInstance(labelGetter.invoke(menu), rows, Proxy.newProxyInstance(
            function1.classLoader, arrayOf(function1), BoardMenuHandler(delegate, index, boardId, unit),
        )) ?: menu
    }.onFailure {
        XposedBridge.log("NexAlloy Pinterest: board menu kept Pinterest's own (${it.javaClass.simpleName})")
        menu
    }.getOrDefault(menu)

    builder.hookMethod {
        after { param ->
            if (param.hasThrowable()) return@after
            val menu = param.result ?: return@after
            param.result = decorate(menu, param.args[1] ?: return@after)
        }
    }
}

/**
 * Clones one of the menu's own rows with the given title resource and substitution text at
 * [index], trying every int and String constructor parameter pair until the clone reads back
 * with the requested index and shows the label. Ported from browzomje's BoardMenuRowFactory
 * with HushPinterest's titleResVariableSubstitution text.
 */
private fun cloneBoardRow(template: Any, titleRes: Int, index: Int, text: String): Any? {
    val rowClass = template.javaClass
    val indexGetter = rowClass.declaredMethods.singleOrNull {
        it.name == "getIndex" && it.parameterTypes.isEmpty() && it.returnType == Int::class.javaPrimitiveType
    } ?: return null
    indexGetter.isAccessible = true
    // The title id is the only remaining no-argument int getter, the check browzomje relied on.
    val titleGetter = rowClass.declaredMethods.singleOrNull {
        it.parameterTypes.isEmpty() && it.returnType == Int::class.javaPrimitiveType &&
            it.name != "getIndex" && it.name != "hashCode"
    } ?: return null
    titleGetter.isAccessible = true
    val constructor = rowClass.declaredConstructors.maxByOrNull { it.parameterTypes.size } ?: return null
    constructor.isAccessible = true
    val types = constructor.parameterTypes
    val ints = types.indices.filter { types[it] == Int::class.javaPrimitiveType }
    val strings = types.indices.filter { types[it] == String::class.java }
    val iconAt = types.indices.firstOrNull {
        types[it].isEnum && types[it].enumConstants?.any { constant -> constant is Enum<*> && constant.name == "DOWNLOAD" } == true
    }
    val icon = if (iconAt != null) types[iconAt].enumConstants?.firstOrNull { constant -> constant is Enum<*> && constant.name == "DOWNLOAD" } else null
    for (titleAt in ints) for (indexAt in ints) {
        if (titleAt == indexAt) continue
        for (textAt in strings) {
            val arguments = boardRowDefaults(types)
            arguments[titleAt] = titleRes
            arguments[indexAt] = index
            arguments[textAt] = text
            if (iconAt != null && icon != null) arguments[iconAt] = icon
            copyBoardRowTypography(template, arguments, types)
            val row = runCatching { constructor.newInstance(*arguments) }.getOrNull() ?: continue
            // The clone reads back with the requested index and title, and the row's own
            // description shows the substituted label, so the right String parameter won it.
            val matches = runCatching {
                (indexGetter.invoke(row) as? Int) == index &&
                    (titleGetter.invoke(row) as? Int) == titleRes &&
                    row.toString().contains(text)
            }.getOrDefault(false)
            if (matches) return row
        }
    }
    return null
}

/** A typography enum parameter (UI_300 style) copies the template row's own value. */
private fun copyBoardRowTypography(template: Any, arguments: Array<Any?>, types: Array<Class<*>>) {
    for (at in types.indices) {
        val type = types[at]
        if (arguments[at] != null || !type.isEnum) continue
        if (type.enumConstants?.any { it is Enum<*> && it.name == "UI_300" } != true) continue
        val getter = template.javaClass.declaredMethods.firstOrNull {
            it.parameterTypes.isEmpty() && it.returnType == type
        } ?: continue
        runCatching {
            getter.isAccessible = true
            arguments[at] = getter.invoke(template)
        }
    }
}

private fun boardRowDefaults(types: Array<Class<*>>): Array<Any?> = Array(types.size) { at ->
    when (types[at]) {
        Boolean::class.javaPrimitiveType -> false
        Int::class.javaPrimitiveType -> 0
        Long::class.javaPrimitiveType -> 0L
        Float::class.javaPrimitiveType -> 0f
        Double::class.javaPrimitiveType -> 0.0
        Short::class.javaPrimitiveType -> 0.toShort()
        Byte::class.javaPrimitiveType -> 0.toByte()
        Char::class.javaPrimitiveType -> ' '
        else -> null
    }
}

/**
 * The wrapped menu handler: [index] starts the board download, any other row goes to
 * Pinterest's own handler as it was. Ported from HushPinterest's BoardDownloads.route.
 */
private class BoardMenuHandler(
    private val delegate: Any,
    private val index: Int,
    private val boardId: String,
    private val unit: Any?,
) : InvocationHandler {
    override fun invoke(proxy: Any, method: Method, args: Array<Any?>?): Any? {
        if (args?.size == 1 && args[0] == index) {
            BoardDownloadStore.start(boardId)
            return unit
        }
        return try {
            method.invoke(delegate, *(args ?: arrayOfNulls<Any?>(0)))
        } catch (thrown: InvocationTargetException) {
            throw thrown.targetException
        }
    }
}
