/*
 * Ported from browzomje-patches (GPL-3.0):
 * patches/src/main/kotlin/app/browzomje/patches/pinterest/pin_menu/copy_link/
 * extensions/extension/src/main/java/app/browzomje/extension/pinterest/PinterestUtils.java (addCopyLinkOption)
 * Runtime hook translation for NexAlloy; Pinterest 14.45.0.
 *
 * The donor searched the menu view graph for the Pin model and copied whatever CDN
 * URL it had captured; this port reads the same Pin model the native menu holds
 * (verified 14.45.0 bindings, also used by PinterestDownloadMedia) and resolves the
 * original image or best video URL, so it needs no object-graph walk.
 */
package io.github.nexalloy.revanced.pinterest

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.ContextWrapper
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import app.morphe.extension.shared.Utils
import de.robv.android.xposed.XposedBridge
import io.github.nexalloy.PatchExecutor
import io.github.nexalloy.hookMethod
import io.github.nexalloy.patch
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.util.concurrent.atomic.AtomicInteger

/** All obfuscated members below were verified against Pinterest 14.45.0. */
val PinterestCopyDirectLink = patch(
    name = "Copy direct link",
    description = "Adds a Copy direct link option to the Pin overflow menu that copies the " +
        "direct CDN media link (original image, else best video) instead of the pin.it " +
        "short link. Pinterest 14.45.0.",
) {
    check(installedVersionName == "14.45.0") {
        "Pinterest media bindings support 14.45.0 only"
    }
    val bindings = runCatching { resolveDirectLinkBindings() }.getOrElse {
        XposedBridge.log("NexAlloy Pinterest: copy direct link skipped, menu bindings missing (${it.javaClass.simpleName})")
        return@patch
    }
    val errors = AtomicInteger()
    // PinterestDownloadMedia replaces the native Download image row and inserts its
    // own video row at the top; this patch only appends its row at the end of the
    // same menu view, so the two never touch each other's rows.
    bindings.createModalView.hookMethod {
        after { param ->
            if (param.hasThrowable()) return@after
            runCatching {
                val pin = bindings.pin.get(param.thisObject) ?: return@runCatching
                val view = bindings.modalView.get(param.thisObject) as? LinearLayout ?: return@runCatching
                val chinese = view.resources.configuration.locales[0].language == "zh"
                val direct = directLinkOf(pin, param.thisObject, bindings)
                view.addView(directLinkRow(view, chinese) {
                    copyDirectLink(view.context, direct, chinese)
                }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            }.onFailure { if (errors.incrementAndGet() <= 5) XposedBridge.log(it) }
        }
    }
    XposedBridge.log("NexAlloy Pinterest: copy direct link menu option installed")
}

private class DirectLinkBindings(
    val createModalView: Method,
    val pin: Field,
    val modalView: Field,
    val imageDownloadUrl: Field,
    val images: Method,
    val videos: Method,
    val imageUrl: Method,
    val variants: Method,
    val videoUrl: Method,
    val width: Method,
    val height: Method,
    val bitrate: Method,
)

private fun PatchExecutor.resolveDirectLinkBindings(): DirectLinkBindings {
    val modal = classLoader.loadClass("com.pinterest.feature.gridactions.modal.view.PinOverflowMenuModalImpl")
    val pinType = classLoader.loadClass("com.pinterest.api.model.uu")
    val imageType = classLoader.loadClass("com.pinterest.api.model.el")
    val videoType = classLoader.loadClass("com.pinterest.api.model.pv0")
    val variantType = classLoader.loadClass("com.pinterest.api.model.tv0")
    val pinField = modal.getDeclaredField("pin").apply { isAccessible = true }
    check(pinField.type == pinType)
    val viewField = modal.getDeclaredField("modalView").apply { isAccessible = true }
    check(LinearLayout::class.java.isAssignableFrom(viewField.type))
    fun getter(type: Class<*>, name: String, result: Class<*>): Method = type.getDeclaredMethod(name).apply {
        check(returnType == result)
        isAccessible = true
    }
    return DirectLinkBindings(
        createModalView = modal.getDeclaredMethod("createModalView", Context::class.java, Bundle::class.java),
        pin = pinField,
        modalView = viewField,
        imageDownloadUrl = modal.getDeclaredField("imageDownloadUrl").apply { isAccessible = true },
        images = getter(pinType, "A5", Map::class.java),
        videos = getter(pinType, "R7", videoType),
        imageUrl = getter(imageType, "j", String::class.java),
        variants = getter(videoType, "g", Map::class.java),
        videoUrl = getter(variantType, "s", String::class.java),
        width = getter(variantType, "t", java.lang.Double::class.java),
        height = getter(variantType, "n", java.lang.Double::class.java),
        bitrate = getter(variantType, "k", java.lang.Double::class.java),
    )
}

/**
 * The direct CDN media link for this Pin: the original image, else the best video,
 * else any supplied image URL, else the menu's own image download URL.
 */
private fun directLinkOf(pin: Any, modal: Any?, bindings: DirectLinkBindings): String? {
    val imageSources = (bindings.images.invoke(pin) as? Map<*, *>).orEmpty().entries.mapNotNull { (key, value) ->
        if (key is String && bindings.imageUrl.declaringClass.isInstance(value)) {
            key to (bindings.imageUrl.invoke(value) as? String)
        } else null
    }.toMap()
    val fallback = runCatching { bindings.imageDownloadUrl.get(modal) }.getOrNull() as? String
    pinterestOriginal(imageSources, fallback)?.let { return it.toString() }
    val video = bindings.videos.invoke(pin) ?: return imageSources.values.firstNotNullOfOrNull {
        pinterestCdnUri(it)?.toString()
    } ?: fallback
    val variants = (bindings.variants.invoke(video) as? Map<*, *>).orEmpty().values.filterNotNull()
        .filter { bindings.videoUrl.declaringClass.isInstance(it) }
        .map {
            PinterestVideo(
                bindings.videoUrl.invoke(it) as? String,
                (bindings.width.invoke(it) as? Number)?.toDouble() ?: 0.0,
                (bindings.height.invoke(it) as? Number)?.toDouble() ?: 0.0,
                (bindings.bitrate.invoke(it) as? Number)?.toDouble() ?: 0.0,
            )
        }
    return pinterestBestVideo(variants)?.toString()
        ?: imageSources.values.firstNotNullOfOrNull { pinterestCdnUri(it)?.toString() }
        ?: fallback
}

/** A menu row in the same simple style PinterestDownloadMedia adds its rows with. */
private fun directLinkRow(view: LinearLayout, chinese: Boolean, onClick: (View) -> Unit): TextView =
    TextView(view.context).apply {
        text = if (chinese) "复制直链" else "Copy direct link"
        textSize = 16f
        gravity = Gravity.CENTER_VERTICAL
        val padding = (20 * resources.displayMetrics.density).toInt()
        setPadding(padding, padding, padding, padding)
        val attrs = context.obtainStyledAttributes(intArrayOf(android.R.attr.selectableItemBackground))
        try { background = attrs.getDrawable(0) } finally { attrs.recycle() }
        setOnClickListener(onClick)
    }

private fun copyDirectLink(context: Context, url: String?, chinese: Boolean) {
    if (url == null) {
        Utils.showToastShort(if (chinese) "未找到此 Pin 的媒体直链" else "No direct media link found")
        return
    }
    runCatching {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("Pinterest", url))
        Utils.showToastShort(if (chinese) "已复制直链" else "Direct link copied")
    }.onFailure {
        XposedBridge.log("NexAlloy Pinterest: copy direct link failed (${it.javaClass.simpleName})")
        Utils.showToastShort(if (chinese) "复制失败" else "Copy failed")
    }
    // Close the overflow menu the way a back press would (the donor's dismissMenu):
    // public Android API, so no obfuscated dismissal call is involved.
    dismissHostMenu(context)
}

@Suppress("DEPRECATION")
private fun dismissHostMenu(context: Context) {
    var current: Context? = context
    for (i in 0 until 10) {
        val candidate = current ?: return
        if (candidate is Activity) {
            runCatching { candidate.onBackPressed() }
                .onFailure { XposedBridge.log("NexAlloy Pinterest: menu stayed open (${it.javaClass.simpleName})") }
            return
        }
        if (candidate !is ContextWrapper) return
        current = candidate.baseContext
    }
}
