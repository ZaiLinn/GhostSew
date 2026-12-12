/*
 * Runtime port of the long-press download of browzomje-patches (GPL-3.0,
 * extensions/.../ContextMenuDownload.java, ComposePinDownload.java and
 * patches/.../pin_menu/context_menu/ContextMenuDownloadPatch.kt) with the
 * pin binding HushPinterest's LongPressDownload.java verified for
 * (GPL-3.0-only, https://github.com/SysAdminDoc/HushPinterest).
 *
 * 14.45.0 bindings verified against the shipped base APK:
 *  - the round menu com.pinterest.ui.menu.ContextMenuView (inflated from
 *    layouts, so its name is kept) receives its buttons through the single
 *    void a(List) and the long-pressed model through the show method
 *    n(b90.d, gp1.c), whose event exposes it with a();
 *  - the newer list menu (Pinterest's android_longpress_menu_v2) is built
 *    by ja3.u0.l(Activity, rd2.z, l22.e) through h82.a.q(ia3.s0), and its
 *    option dispatch runs in ja3.g.invokeSuspend, which carries the option
 *    in ja3.a0.b and the pin in ja3.a0.c -> ja3.y0.a -> ia3.a.a.
 *  - a board tile binds the board model instead of a pin, and downloads
 *    that board's captured pins.
 */
package io.github.nexalloy.revanced.pinterest

import android.app.Activity
import android.content.Context
import android.graphics.drawable.Drawable
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import app.morphe.extension.shared.Utils
import de.robv.android.xposed.XposedBridge
import io.github.nexalloy.PatchExecutor
import io.github.nexalloy.hookMethod
import io.github.nexalloy.patch
import java.lang.reflect.Field
import java.lang.reflect.InvocationHandler
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.lang.reflect.Proxy
import java.util.Collections
import java.util.WeakHashMap
import java.util.concurrent.atomic.AtomicInteger

val PinterestLongPressDownload = patch(
    name = "Long-press download",
    description = "Adds a download button to the long-press menu of a grid pin, both the round menu and the newer list menu. A long-pressed board tile downloads that board's loaded pins. Ported from browzomje-patches and HushPinterest. Pinterest 14.45.0 only.",
) {
    check(installedVersionName == "14.45.0") {
        "Pinterest long-press menu bindings support 14.45.0 only"
    }
    val round = runCatching {
        installLongPressRoundMenu()
    }.onFailure {
        XposedBridge.log("NexAlloy Pinterest: long-press round menu skipped (${it.javaClass.simpleName})")
    }.getOrDefault(false)
    val list = runCatching {
        installLongPressListMenu()
    }.onFailure {
        XposedBridge.log("NexAlloy Pinterest: long-press list menu skipped (${it.javaClass.simpleName})")
    }.getOrDefault(false)
    if (round || list) XposedBridge.log("NexAlloy Pinterest: long-press download hooks installed (round=$round list=$list)")
}

// ---------------------------------------------------------------- round menu

private fun PatchExecutor.installLongPressRoundMenu(): Boolean {
    if (!PinGridModels.ensure(classLoader)) return false
    BoardDownloadStore.bind(appContext)
    val menuType = classLoader.loadClass("com.pinterest.ui.menu.ContextMenuView")
    val eventType = classLoader.loadClass("b90.d")
    val modelGetter = eventType.getDeclaredMethod("a").apply { isAccessible = true }
    val show = menuType.getDeclaredMethod("n", eventType, classLoader.loadClass("gp1.c"))
    val list = menuType.getDeclaredMethod("a", List::class.java).apply {
        check(returnType == Void.TYPE) { "Unexpected ContextMenuView item list method" }
    }
    val downloads = PinterestDownloads(appContext)
    val errors = AtomicInteger()
    // The menu binds its model only when the show call carries a pin or a board; the item list
    // is built first, so the button's click reads the binding at click time.
    val bindings = Collections.synchronizedMap(WeakHashMap<Any, Any>())
    show.hookMethod {
        before { param ->
            runCatching {
                val model = modelGetter.invoke(param.args[0])
                if (PinGridModels.isPin(model) || PinGridModels.isBoard(model)) {
                    bindings[param.thisObject] = model
                }
            }.onFailure {
                if (errors.incrementAndGet() <= 3) XposedBridge.log("NexAlloy Pinterest: long-press binding kept the original menu (${it.javaClass.simpleName})")
            }
        }
    }
    list.hookMethod {
        before { param ->
            val menu = param.thisObject as? View ?: return@before
            val items = param.args[0] as? MutableList<Any> ?: return@before
            runCatching {
                bindings.remove(menu)
                appendLongPressItem(menu, items, bindings, downloads)
            }.onFailure {
                if (errors.incrementAndGet() <= 3) XposedBridge.log("NexAlloy Pinterest: long-press button skipped (${it.javaClass.simpleName})")
            }
        }
    }
    return true
}

/**
 * Inflates Pinterest's own round-menu button, styled from a sibling, and appends it to the
 * button list before the menu lays them out. Ported from browzomje's ContextMenuDownload.
 */
private fun appendLongPressItem(
    menu: View,
    items: MutableList<Any>,
    bindings: Map<Any, Any>,
    downloads: PinterestDownloads,
) {
    val sibling = items.firstOrNull { it is View } as? View ?: return
    val layoutId = menu.resources.getIdentifier("contextmenu_item", "layout", "com.pinterest")
    if (layoutId == 0) return
    val item = LayoutInflater.from(menu.context).inflate(layoutId, null) ?: return
    setLongPressLabel(item, longPressLabel(menu))
    val icon = loadLongPressIcon(menu.context) ?: return
    if (!applyLongPressAppearance(menu.context, item, sibling, icon)) return
    item.setOnClickListener { clicked ->
        runCatching {
            val bound = bindings[menu]
            when {
                PinGridModels.isBoard(bound) ->
                    PinGridModels.boardId(bound as Any)?.let { BoardDownloadStore.start(it) }
                PinGridModels.isPin(bound) -> {
                    val pin = bound as Any
                    val media = PinGridModels.resolve(pin)
                    if (media == null) {
                        Utils.showToastShort(longPressMissingText(clicked.context))
                    } else {
                        downloads.enqueue(media.source, PinGridModels.pinId(pin), media.video)
                    }
                }
                else -> Utils.showToastShort(longPressMissingText(clicked.context))
            }
        }.onFailure {
            XposedBridge.log("NexAlloy Pinterest: long-press download failed (${it.javaClass.simpleName})")
        }
    }
    items.add(item)
}

private fun longPressLabel(view: View): String =
    if (view.resources.configuration.locales[0].language == "zh") "下载" else "Download"

private fun longPressMissingText(context: Context): String =
    if (context.resources.configuration.locales[0].language == "zh") "无法解析此 pin 的媒体地址" else "This pin's media address is unavailable"

/**
 * The label sits in the button's only String field; the menu reads it to write the center text
 * while the finger is down.
 */
private fun setLongPressLabel(item: View, label: String) {
    for (field in item.javaClass.declaredFields) {
        if (field.type != String::class.java || Modifier.isStatic(field.modifiers)) continue
        runCatching { field.isAccessible = true; field.set(item, label) }
        return
    }
}

private fun loadLongPressIcon(context: Context): Drawable? {
    val id = context.resources.getIdentifier("ic_vr_download_gestalt", "drawable", "com.pinterest")
    if (id == 0) return null
    return runCatching { context.getDrawable(id) }.getOrNull()
}

/**
 * The icon goes into the button's one Drawable field (Pinterest redraws from it on state
 * changes) and its ImageView; the presentation booleans and colour ints copy from a sibling.
 * Non-colour ints never copy: one of them is the action id the menu compares against.
 */
private fun applyLongPressAppearance(context: Context, item: View, sibling: View, icon: Drawable): Boolean {
    val ourIcon = findImageView(item) ?: return false
    val iconField = item.javaClass.declaredFields.singleOrNull {
        it.type == Drawable::class.java && !Modifier.isStatic(it.modifiers)
    } ?: return false
    if (runCatching { iconField.isAccessible = true; iconField.set(item, icon) }.isFailure) return false
    ourIcon.setImageDrawable(icon)
    runCatching {
        for (field in item.javaClass.declaredFields) {
            if (Modifier.isStatic(field.modifiers)) continue
            field.isAccessible = true
            val type = field.type
            if (type != Drawable::class.java && Drawable::class.java.isAssignableFrom(type)) {
                field.set(item, field.get(sibling))
            } else if (type == Boolean::class.javaPrimitiveType) {
                field.setBoolean(item, field.getBoolean(sibling))
            } else if (type == Int::class.javaPrimitiveType) {
                copyLongPressColour(context, field, sibling, item)
            }
        }
    }
    val siblingIcon = findImageView(sibling)
    if (siblingIcon != null) {
        ourIcon.background = siblingIcon.background
        ourIcon.scaleType = siblingIcon.scaleType
        ourIcon.setPaddingRelative(
            siblingIcon.paddingStart, siblingIcon.paddingTop,
            siblingIcon.paddingEnd, siblingIcon.paddingBottom,
        )
        ourIcon.colorFilter = siblingIcon.colorFilter
    }
    return true
}

/** An int copies only when it resolves as a colour; anything else is a semantic id. */
private fun copyLongPressColour(context: Context, field: Field, sibling: View, item: View) {
    val value = field.getInt(sibling)
    if (value == 0) return
    if (runCatching { context.getColor(value) }.isSuccess) field.setInt(item, value)
}

private fun findImageView(view: View): ImageView? {
    if (view is ImageView) return view
    if (view is ViewGroup) {
        for (at in 0 until view.childCount) {
            findImageView(view.getChildAt(at))?.let { return it }
        }
    }
    return null
}

// ---------------------------------------------------------------- newer list menu

private fun PatchExecutor.installLongPressListMenu(): Boolean {
    if (!PinGridModels.ensure(classLoader)) return false
    val inListMenu = ThreadLocal.withInitial { false }
    val openList = classLoader.loadClass("ja3.u0")
        .getDeclaredMethod("l", Activity::class.java, classLoader.loadClass("rd2.z"), classLoader.loadClass("l22.e"))
    val query = classLoader.loadClass("h82.a")
        .getDeclaredMethod("q", classLoader.loadClass("ia3.s0"))
        .apply { check(returnType == ArrayList::class.java) { "Unexpected options provider method" } }
    // The options provider serves other surfaces too; the flag marks the pin long-press menu.
    openList.hookMethod {
        before { inListMenu.set(true) }
        after { inListMenu.set(false) }
    }
    val icon = classLoader.loadClass("d52.o0").getField("DOWNLOAD").get(null)
    val labelRes = appContext.resources.getIdentifier("download", "string", "com.pinterest")
    check(labelRes != 0) { "Pinterest download string resource missing" }
    val pairConstructor = classLoader.loadClass("kotlin.Pair").getConstructor(Any::class.java, Any::class.java)
    val optionType = classLoader.loadClass("ia3.z")
    query.hookMethod {
        after { param ->
            if (!inListMenu.get() || param.hasThrowable()) return@after
            val options = param.result as? ArrayList<Any> ?: return@after
            runCatching {
                options.add(Proxy.newProxyInstance(
                    optionType.classLoader, arrayOf(optionType),
                    LongPressListOption(pairConstructor.newInstance(icon, labelRes)),
                ))
            }.onFailure {
                XposedBridge.log("NexAlloy Pinterest: list menu download option skipped (${it.javaClass.simpleName})")
            }
        }
    }
    // Consume the tap on our own option before the native dispatcher's enum branches run.
    val stateType = classLoader.loadClass("ja3.a0")
    val optionField = stateType.getDeclaredField("b").apply { isAccessible = true }
    check(optionField.type == optionType) { "Unexpected list menu option state field" }
    val payloadField = stateType.getDeclaredField("c").apply { isAccessible = true }
    val payloadType = classLoader.loadClass("ja3.y0")
    val pinHolderField = payloadType.getDeclaredField("a").apply { isAccessible = true }
    val pinHolderType = classLoader.loadClass("ia3.a")
    check(pinHolderField.type == pinHolderType) { "Unexpected list menu pin payload field" }
    val pinField = pinHolderType.getDeclaredField("a").apply { isAccessible = true }
    val unit = runCatching {
        val type = classLoader.loadClass("kotlin.Unit")
        type.declaredFields.single { it.type == type && Modifier.isStatic(it.modifiers) }.get(null)
    }.getOrNull()
    val stateField = classLoader.loadClass("ja3.g").getDeclaredField("v").apply { isAccessible = true }
    check(stateField.type == stateType) { "Unexpected list menu action state field" }
    val downloads = PinterestDownloads(appContext)
    val errors = AtomicInteger()
    classLoader.loadClass("ja3.g").getDeclaredMethod("invokeSuspend", Any::class.java).hookMethod {
        before { param ->
            if (unit == null) return@before
            runCatching {
                val state = stateField.get(param.thisObject) ?: return@runCatching
                val option = optionField.get(state) ?: return@runCatching
                if (!Proxy.isProxyClass(option.javaClass) ||
                    Proxy.getInvocationHandler(option) !is LongPressListOption
                ) return@runCatching
                val payload = payloadField.get(state)
                if (!payloadType.isInstance(payload)) return@runCatching
                val holder = pinHolderField.get(payload) ?: return@runCatching
                val pin = pinField.get(holder)
                if (PinGridModels.isPin(pin)) {
                    val media = PinGridModels.resolve(pin as Any)
                    if (media != null) downloads.enqueue(media.source, PinGridModels.pinId(pin), media.video)
                }
                param.result = unit
            }.onFailure {
                if (errors.incrementAndGet() <= 3) XposedBridge.log("NexAlloy Pinterest: list menu download action skipped (${it.javaClass.simpleName})")
            }
        }
    }
    return true
}

/**
 * The Download option of the newer list menu: a proxy of the native option interface answering
 * the two methods the menu renders from, with the native Download icon and string resource.
 */
private class LongPressListOption(private val presentation: Any) : InvocationHandler {
    override fun invoke(proxy: Any, method: Method, args: Array<Any?>?): Any? = when (method.name) {
        "iconAndLabel" -> presentation
        "getAnalyticsName" -> "download"
        "toString" -> "NexAlloy long-press download option"
        "equals" -> proxy === args?.getOrNull(0)
        "hashCode" -> System.identityHashCode(proxy)
        else -> null
    }
}
