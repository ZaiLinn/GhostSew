/*
 * Runtime port of the single-pin download part of HushPinterest's
 * DownloadPinsPatch.kt (GPL-3.0-only,
 * https://github.com/SysAdminDoc/HushPinterest, extensions/.../actions/
 * PinMedia.java and PinDownloads.java), degraded from the source's grid
 * multi-select: the selection UI, the persistent Download history ledger,
 * the Save list manifest and the copy/share image rows all sit on
 * extension infrastructure NexAlloy's patches do not carry, so this port
 * keeps only what PinterestDownloadMedia does not already cover: the video
 * of a story pin, which the source resolved from the pin's pages (#45) and
 * which the top-level videos map of the existing patch misses.
 *
 * The overflow menu row is appended beside PinterestDownloadMedia's own
 * rows, never replacing any of them.
 */
package io.github.nexalloy.revanced.pinterest

import android.content.Context
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import de.robv.android.xposed.XposedBridge
import io.github.nexalloy.PatchExecutor
import io.github.nexalloy.hookMethod
import io.github.nexalloy.patch
import java.util.concurrent.atomic.AtomicInteger

val PinterestDownloadPins = patch(
    name = "Download pins",
    description = "Adds a Download pin video row to the pin overflow menu for the videos Pinterest keeps on a story pin's pages, which the top-level video map misses. The grid multi-select of the source patch is not ported. Pinterest 14.45.0 only.",
) {
    check(installedVersionName == "14.45.0") {
        "Pinterest pin menu bindings support 14.45.0 only"
    }
    val installed = runCatching {
        installPinGridStoryDownload()
    }.onFailure {
        XposedBridge.log("NexAlloy Pinterest: Download pins skipped (${it.javaClass.simpleName})")
    }.getOrDefault(false)
    if (installed) XposedBridge.log("NexAlloy Pinterest: Download pins hooks installed")
}

private fun PatchExecutor.installPinGridStoryDownload(): Boolean {
    if (!PinGridModels.ensure(classLoader)) return false
    val modal = classLoader.loadClass("com.pinterest.feature.gridactions.modal.view.PinOverflowMenuModalImpl")
    val pinField = modal.getDeclaredField("pin").apply { isAccessible = true }
    val viewField = modal.getDeclaredField("modalView").apply { isAccessible = true }
    check(LinearLayout::class.java.isAssignableFrom(viewField.type)) { "Pinterest overflow menu layout field changed" }
    val carousel = modal.getDeclaredField("isCarousel").apply {
        isAccessible = true
        check(type == Boolean::class.javaPrimitiveType) { "Pinterest overflow menu carousel flag changed" }
    }
    val downloads = PinterestDownloads(appContext)
    val errors = AtomicInteger()
    modal.getDeclaredMethod("createModalView", Context::class.java, Bundle::class.java).hookMethod {
        after { param ->
            if (param.hasThrowable()) return@after
            runCatching {
                val pin = pinField.get(param.thisObject) ?: return@runCatching
                // Carousel pins would need the selected child's model, which stays unverified;
                // the top-level videos map already belongs to PinterestDownloadMedia's row.
                if (carousel.getBoolean(param.thisObject)) return@runCatching
                if (PinGridModels.videoSource(pin) != null) return@runCatching
                val story = PinGridModels.storyVideo(pin) ?: return@runCatching
                val view = viewField.get(param.thisObject) as? LinearLayout ?: return@runCatching
                val chinese = view.resources.configuration.locales[0].language == "zh"
                addPinGridRow(view, if (chinese) "下载 pin 视频" else "Download pin video") {
                    downloads.enqueue(story, PinGridModels.pinId(pin), true)
                }
            }.onFailure {
                if (errors.incrementAndGet() <= 5) XposedBridge.log("NexAlloy Pinterest: story pin video row skipped (${it.javaClass.simpleName})")
            }
        }
    }
    return true
}

/** The appended-row style of PinterestDownloadMedia's own rows, inserted at the menu top. */
private fun addPinGridRow(view: LinearLayout, label: String, action: () -> Unit) {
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
