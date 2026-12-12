/*
 * Ported from /tmp/port-review/Pixiv-Patched (Piracola, GPL-3.0):
 *   patches/src/main/kotlin/app/morphe/patches/pixiv/PixivAiFlaggerPatch.kt
 *   extensions/pixiv/src/main/kotlin/app/morphe/extension/pixiv/aiflag/AiUiHelper.kt
 *   extensions/pixiv/src/main/kotlin/app/morphe/extension/pixiv/aiflag/AiDetectionHelper.kt
 *
 * The original build-time patch injected calls to an extension helper class at the
 * head of ThumbnailView's bind method; this runtime port hooks the same method and
 * applies the (fixed-default) UI inline. Pure toggle, no settings UI.
 *
 * Verified against the Pixiv 6.205.0 jadx dump:
 *  - jp.pxv.android.feature.commonlist.view.ThumbnailView.d(ce7, boolean, Integer)
 *    (the source patch's anchor: method "d" with three parameters)
 *  - ThumbnailView descends from FrameLayout, so an overlay badge can be attached.
 *  - The illust entity (ce7, "PixivIllust") carries illustAiType in the int field
 *    "x" on 6.205.0 (the 6.202.x builds used "w", which is the series field here).
 */

package io.github.nexalloy.revanced.pixiv

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import app.morphe.extension.shared.Logger
import de.robv.android.xposed.XposedBridge
import io.github.nexalloy.hookMethod
import io.github.nexalloy.patch
import java.lang.reflect.Field
import java.util.concurrent.ConcurrentHashMap

private const val PIXIV_AI_TARGET_VERSION = "6.205.0"

/** Attached badge tag, so recycled thumbnails can find and reuse/hide the badge. */
private const val AI_BADGE_TAG = "nexalloy_ai_badge"

/** Fixed default of the source patch's "dim thumbnails" option. */
private const val AI_THUMB_ALPHA = 0.25f

private val aiTypeFields = ConcurrentHashMap<Class<*>, Field?>()

/** Pixiv illustAiType: 2+ marks an AI-generated work. */
private fun isAiWork(illust: Any?): Boolean {
    if (illust == null) return false
    val field = aiTypeFields[illust.javaClass] ?: findAiTypeField(illust.javaClass)
    if (field != null) {
        aiTypeFields[illust.javaClass] = field
    }
    return runCatching { field != null && field.getInt(illust) >= 2 }.getOrDefault(false)
}

/**
 * The illustAiType property keeps its Kotlin name only inside metadata; the backing
 * field is obfuscated. "x" is the 6.205.0 field (6.202.x used "w"); "illustAiType"
 * stays first so a future un-obfuscated build resolves as well.
 */
private fun findAiTypeField(clazz: Class<*>): Field? {
    var current: Class<*>? = clazz
    while (current != null && current != Any::class.java) {
        for (name in arrayOf("illustAiType", "x")) {
            runCatching { current!!.getDeclaredField(name) }.getOrNull()?.let { field ->
                field.isAccessible = true
                if (field.type == Integer.TYPE) return field
            }
        }
        current = current.superclass
    }
    return null
}

private fun aiDpToPx(context: Context, dp: Float): Int =
    TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, dp, context.resources.displayMetrics).toInt()

private fun showAiBadge(parent: ViewGroup, context: Context) {
    var badge = parent.findViewWithTag<TextView>(AI_BADGE_TAG)
    if (badge == null) {
        badge = TextView(context).apply {
            tag = AI_BADGE_TAG
            text = "AI"
            textSize = 10f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(android.graphics.Color.WHITE)
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                setColor(0xFFDC2626.toInt())
                cornerRadius = aiDpToPx(context, 4f).toFloat()
            }
            val pxH = aiDpToPx(context, 5f)
            val pxV = aiDpToPx(context, 2f)
            setPadding(pxH, pxV, pxH, pxV)
            val margin = aiDpToPx(context, 6f)
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                topMargin = margin
                leftMargin = margin
                marginStart = margin
            }
        }
        parent.addView(badge)
    }
    badge.visibility = View.VISIBLE
    badge.bringToFront()
}

private fun hideAiBadge(parent: ViewGroup) {
    parent.findViewWithTag<View>(AI_BADGE_TAG)?.visibility = View.GONE
}

private fun aiLogFailure(tag: String, t: Throwable) {
    Logger.printException({ "NexAlloy Pixiv: AI work flagger $tag" }, (t as? Exception) ?: Exception(t))
}

val PixivAiWorkFlagger = patch(
    name = "AI work flagger",
    description = "Marks AI-generated works in feed and search grids with an [AI] badge and dims " +
        "their thumbnails, based on the work's illustAiType flag. Pure toggle with the source " +
        "patch's defaults: no hiding, no artist blocking and no tag blacklist. " +
        "Adapted for Pixiv 6.205.0.",
    use = false,
    prewarmDexKit = false,
) {
    val versionName = runCatching {
        installedVersionName
    }.getOrNull()
    if (versionName != PIXIV_AI_TARGET_VERSION) {
        Logger.printInfo {
            "NexAlloy Pixiv: AI work flagger binds 6.205.0 anchors only, " +
                "skipping (installed ${versionName ?: "unknown"})"
        }
        return@patch
    }

    val thumbnailClass = runCatching {
        classLoader.loadClass("jp.pxv.android.feature.commonlist.view.ThumbnailView")
    }.getOrNull()
    if (thumbnailClass == null) {
        Logger.printInfo { "NexAlloy Pixiv: ThumbnailView not found, AI flagger disabled" }
        return@patch
    }

    // The source patch injected its helper at instruction 1 of the three-parameter
    // bind method "d"; hooking the whole method and acting afterwards is equivalent.
    val bindMethod = runCatching {
        thumbnailClass.declaredMethods.single { it.name == "d" && it.parameterTypes.size == 3 }
    }.getOrNull()
    if (bindMethod == null) {
        Logger.printInfo { "NexAlloy Pixiv: ThumbnailView.d(illust, boolean, Integer) not found, AI flagger disabled" }
        return@patch
    }

    bindMethod.hookMethod {
        after { param ->
            runCatching {
                val thumbnail = param.thisObject as? ViewGroup ?: return@after
                val illust = param.args[0] ?: return@after
                val context = thumbnail.context
                val imageResId = context.resources.getIdentifier("image_view", "id", context.packageName)
                val imageView = if (imageResId != 0) thumbnail.findViewById<ImageView>(imageResId) else null

                if (isAiWork(illust)) {
                    imageView?.alpha = AI_THUMB_ALPHA
                    showAiBadge(thumbnail, context)
                } else {
                    // The view is recycled: restore what a previous AI binding changed.
                    imageView?.alpha = 1.0f
                    hideAiBadge(thumbnail)
                }
            }.onFailure { aiLogFailure("thumbnail hook failed", it) }
        }
    }

    XposedBridge.log("NexAlloy Pixiv: AI work flagger enabled (badge + dimmed thumbnails)")
}
