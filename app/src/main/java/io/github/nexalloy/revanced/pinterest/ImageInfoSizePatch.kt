/*
 * Ported from HushPinterest (https://github.com/SysAdminDoc/HushPinterest), GPL-3.0-only:
 * patches/src/main/kotlin/app/morphe/patches/pinterest/ui/ShowImageSizePatch.kt
 * extensions/pinterest/src/main/java/app/hushpinterest/extension/pinterest/ui/PostedDate.java (size part)
 * Runtime hook translation for NexAlloy; Pinterest 14.45.0.
 *
 * The donor's optional file-size readout (one HEAD request per Pin) was cut: this
 * port always shows the width and height of the largest image copy Pinterest
 * sent with the Pin, plus its megapixels. Videos show nothing.
 */
package io.github.nexalloy.revanced.pinterest

import android.widget.LinearLayout
import de.robv.android.xposed.XposedBridge
import io.github.nexalloy.hookMethod
import io.github.nexalloy.patch
import java.lang.reflect.Method
import java.util.concurrent.atomic.AtomicInteger

/** All obfuscated members below were verified against Pinterest 14.45.0. */
val PinterestShowImageSize = patch(
    name = "Show image size",
    description = "Shows an image Pin's width and height (of the largest copy Pinterest " +
        "sent with it, which can be smaller than the original upload) under its title, " +
        "beside the posted date when that is on. Videos show nothing. Pinterest 14.45.0.",
) {
    check(installedVersionName == "14.45.0") {
        "Pinterest closeup bindings support 14.45.0 only"
    }
    // Same title module as Show posted date: lu.n3.updatePin(uu), the one closeup
    // module whose constructor builds the title row that reads the metadata chevron.
    val bindings = runCatching {
        val pinType = classLoader.loadClass("com.pinterest.api.model.uu")
        val imageType = classLoader.loadClass("com.pinterest.api.model.el")
        val videoType = classLoader.loadClass("com.pinterest.api.model.pv0")
        fun getter(type: Class<*>, name: String, result: Class<*>): Method =
            type.getDeclaredMethod(name).apply {
                check(returnType == result)
                isAccessible = true
            }
        ImageInfoBindings(
            updatePin = classLoader.loadClass("lu.n3").getDeclaredMethod("updatePin", pinType).apply {
                check(returnType == Void.TYPE && !java.lang.reflect.Modifier.isStatic(modifiers))
            },
            images = getter(pinType, "A5", Map::class.java),
            videos = getter(pinType, "R7", videoType),
            // el.k()/el.h() read the fields Gson maps from the JSON names "width"/"height".
            width = getter(imageType, "k", java.lang.Double::class.java),
            height = getter(imageType, "h", java.lang.Double::class.java),
        )
    }.getOrElse {
        XposedBridge.log("NexAlloy Pinterest: image size skipped, closeup bindings missing (${it.javaClass.simpleName})")
        return@patch
    }
    val errors = AtomicInteger()
    bindings.updatePin.hookMethod {
        before { param ->
            runCatching {
                val module = param.thisObject as? LinearLayout ?: return@runCatching
                val pin = param.args[0] ?: return@runCatching
                val text = imageInfoSizeText(module, pin, bindings)
                ImageInfoTitleLine.update(module, ImageInfoTitleLine.IMAGE_SIZE, text)
            }.onFailure { if (errors.incrementAndGet() <= 5) XposedBridge.log(it) }
        }
    }
    XposedBridge.log("NexAlloy Pinterest: image size line installed")
}

private class ImageInfoBindings(
    val updatePin: Method,
    val images: Method,
    val videos: Method,
    val width: Method,
    val height: Method,
)

/** Below this a picture's megapixels would read as nothing (donor's SMALLEST_MEGAPIXELS). */
private const val IMAGE_INFO_SMALLEST_MEGAPIXELS = 0.1

/** The image keys Pinterest labels an original copy with. */
private val IMAGE_INFO_ORIGINALS: Set<String?> = setOf("orig", "originals", "original")

/**
 * The size part for this Pin: the width and height of its largest supplied image
 * copy, preferring an original; null for a video, a non-Pin or a Pin that came
 * without usable sizes, which clears the line part (donor's imageSize()/sizeText()).
 */
private fun imageInfoSizeText(module: LinearLayout, pin: Any?, bindings: ImageInfoBindings): String? {
    if (pin == null || bindings.videos.invoke(pin) != null) return null
    val imageType = bindings.width.declaringClass
    val supplied = (bindings.images.invoke(pin) as? Map<*, *>).orEmpty().entries.mapNotNull { (key, value) ->
        if (!imageType.isInstance(value)) return@mapNotNull null
        val w = (bindings.width.invoke(value) as? Number)?.toDouble()
        val h = (bindings.height.invoke(value) as? Number)?.toDouble()
        if (w != null && h != null && w > 0 && h > 0) Triple(key as? String, w, h) else null
    }
    if (supplied.isEmpty()) return null
    // An original copy stands for the upload; otherwise the largest by area is the
    // biggest copy Pinterest sent, as the donor's resolution chooses.
    val original = supplied.firstOrNull { it.first in IMAGE_INFO_ORIGINALS }
    val (_, w, h) = original ?: supplied.maxBy { it.second * it.third }
    val locale = module.resources.configuration.locales[0]
    var text = String.format(locale, "%d × %d", w.toInt(), h.toInt())
    val megapixels = w * h / 1_000_000.0
    if (megapixels >= IMAGE_INFO_SMALLEST_MEGAPIXELS) {
        text += " · " + String.format(locale, "%.1f MP", megapixels)
    }
    // Isolate the text for bidirectional text (FSI/PDI), as the donor does.
    return "⁨$text⁩"
}
