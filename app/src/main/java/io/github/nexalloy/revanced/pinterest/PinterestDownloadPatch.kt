package io.github.nexalloy.revanced.pinterest

import android.content.Context
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import app.morphe.extension.shared.Utils
import de.robv.android.xposed.XposedBridge
import io.github.nexalloy.hookMethod
import io.github.nexalloy.patch
import java.lang.reflect.Method
import java.lang.ref.WeakReference
import java.util.Collections
import java.util.WeakHashMap
import java.util.concurrent.atomic.AtomicInteger

/** All obfuscated media members below were verified against Pinterest 14.45.0. */
val PinterestDownloadMedia = patch(
    name = "Download videos and original images",
    description = "Makes Download image save the original and adds video downloads to the Pin overflow menu. Pinterest 14.45.0.",
) {
    check(installedVersionName == "14.45.0") {
        "Pinterest media bindings support 14.45.0 only"
    }
    val modal = classLoader.loadClass("com.pinterest.feature.gridactions.modal.view.PinOverflowMenuModalImpl")
    val pinType = classLoader.loadClass("com.pinterest.api.model.uu")
    val imageType = classLoader.loadClass("com.pinterest.api.model.el")
    val videoType = classLoader.loadClass("com.pinterest.api.model.pv0")
    val variantType = classLoader.loadClass("com.pinterest.api.model.tv0")
    val pinField = modal.getDeclaredField("pin").apply { isAccessible = true }
    check(pinField.type == pinType)
    val viewField = modal.getDeclaredField("modalView").apply { isAccessible = true }
    check(LinearLayout::class.java.isAssignableFrom(viewField.type))
    val fallback = modal.getDeclaredField("imageDownloadUrl").apply { isAccessible = true }
    val carousel = modal.getDeclaredField("isCarousel").apply {
        isAccessible = true
        check(type == Boolean::class.javaPrimitiveType)
    }
    val imageIndex = modal.getDeclaredField("pinImageIndex").apply {
        isAccessible = true
        check(type == Int::class.javaPrimitiveType)
    }
    fun getter(type: Class<*>, name: String, result: Class<*>): Method = type.getDeclaredMethod(name).apply {
        check(returnType == result)
        isAccessible = true
    }
    val images = getter(pinType, "A5", Map::class.java)
    val videos = getter(pinType, "R7", videoType)
    val pinId = getter(pinType, "c", String::class.java)
    val variants = getter(videoType, "g", Map::class.java)
    val imageUrl = getter(imageType, "j", String::class.java)
    val videoUrl = getter(variantType, "s", String::class.java)
    val width = getter(variantType, "t", java.lang.Double::class.java)
    val height = getter(variantType, "n", java.lang.Double::class.java)
    val bitrate = getter(variantType, "k", java.lang.Double::class.java)
    val downloads = PinterestDownloads(appContext)
    val errors = AtomicInteger()
    val menuType = classLoader.loadClass("g61.w")
    val iconType = classLoader.loadClass("d52.o0")
    val downloadLabel = appContext.resources.getIdentifier("save_to_device", "string", "com.pinterest")
    check(downloadLabel != 0) { "Pinterest Download image resource missing" }
    val downloadRows = Collections.synchronizedMap(WeakHashMap<View, WeakReference<View>>())
    // The host creates Download image with save_to_device and the DOWNLOAD icon,
    // then attaches its click listener. Capture that exact native row and replace
    // its listener after createModalView finishes; leave Save/board actions alone.
    menuType.getDeclaredMethod("n0", menuType, Int::class.javaPrimitiveType,
        iconType, Int::class.javaPrimitiveType).hookMethod {
        after { param ->
            if (param.hasThrowable() || param.args[1] != downloadLabel) return@after
            val menu = param.args[0] as? View ?: return@after
            val row = param.result as? View ?: return@after
            downloadRows[menu] = WeakReference(row)
        }
    }
    modal.getDeclaredMethod("createModalView", Context::class.java, Bundle::class.java).hookMethod {
        after { param ->
            if (param.hasThrowable()) return@after
            runCatching {
                val pin = pinField.get(param.thisObject) ?: return@runCatching
                val view = viewField.get(param.thisObject) as? LinearLayout ?: return@runCatching
                // The top-level Pin images/videos can be the carousel cover rather
                // than the selected child. Keep native actions until child mapping
                // is verified; never offer a misleading download for that selection.
                if (carousel.getBoolean(param.thisObject) || imageIndex.getInt(param.thisObject) > 0) return@runCatching
                val id = pinId.invoke(pin) as? String
                val map = images.invoke(pin) as? Map<*, *>
                val imageSources = map.orEmpty().entries.mapNotNull { (key, value) ->
                    if (key is String && imageType.isInstance(value)) key to (imageUrl.invoke(value) as? String) else null
                }.toMap()
                val original = pinterestOriginal(imageSources, fallback.get(param.thisObject) as? String)
                val video = videos.invoke(pin)?.let { variants.invoke(it) as? Map<*, *> }
                val source = pinterestBestVideo(video.orEmpty().values.filterNotNull().filter(variantType::isInstance).map {
                    PinterestVideo(videoUrl.invoke(it) as? String, (width.invoke(it) as Number).toDouble(),
                        (height.invoke(it) as Number).toDouble(), (bitrate.invoke(it) as Number).toDouble())
                })
                val chinese = view.resources.configuration.locales[0].language == "zh"
                fun addRow(label: String, action: () -> Unit) {
                    val row = TextView(view.context).apply {
                        text = label
                        textSize = 16f
                        gravity = Gravity.CENTER_VERTICAL
                        val padding = (20 * resources.displayMetrics.density).toInt()
                        setPadding(padding, padding, padding, padding)
                        val attrs = context.obtainStyledAttributes(intArrayOf(android.R.attr.selectableItemBackground))
                        try { background = attrs.getDrawable(0) } finally { attrs.recycle() }
                        setOnClickListener { action() }
                    }
                    view.addView(row, 0, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                }
                val nativeDownload = downloadRows.remove(view)?.get()
                nativeDownload?.setOnClickListener {
                    if (original != null) downloads.enqueue(original, id, false)
                    else Utils.showToastShort(if (chinese) "无法解析此图片的原图地址" else "Original image URL unavailable")
                }
                source?.let { addRow(if (chinese) "下载视频" else "Download video") { downloads.enqueue(it, id, true) } }
            }.onFailure { if (errors.incrementAndGet() <= 5) XposedBridge.log(it) }
        }
    }
    XposedBridge.log("NexAlloy Pinterest: native Download image replacement and video download installed")
}
