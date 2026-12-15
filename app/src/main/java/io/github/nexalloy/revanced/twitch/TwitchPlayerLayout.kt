package io.github.nexalloy.revanced.twitch

import android.content.res.Configuration
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import de.robv.android.xposed.XposedBridge
import io.github.nexalloy.requireField
import io.github.nexalloy.requireSignature
import io.github.nexalloy.requireSubtypeOf
import io.github.nexalloy.hookMethod
import io.github.nexalloy.patch
import kotlin.math.abs

internal const val IVS_VIEW = "com.twitchrn.player.TwitchIVSPlayerView"

// A fitted or cropped stream fills at least one axis. A stale corner frame
// leaves both axes short by the same proportion, without any centering.
internal fun staleCornerFrame(w: Int, h: Int, x: Float, y: Float, childW: Int, childH: Int): Boolean {
    if (w <= 0 || h <= 0 || abs(x) > 1f || abs(y) > 1f) return false
    if (abs(h - w * 9f / 16f) > 2f) return false
    val sx = childW.toFloat() / w
    val sy = childH.toFloat() / h
    return sx in 0.4f..0.8f && sy in 0.4f..0.8f && abs(sx - sy) < 0.01f
}

internal val TwitchFixPlayerLayout = patch(
    "Fix shrunken portrait video",
    "Refit a live video stuck in the top-left corner of the portrait player.",
    use = true, prewarmDexKit = false, supportedVersions = setOf(TWITCH_322),
) {
    val tagKey = appContext.resources.getIdentifier("react_test_id", "id", TWITCH_PACKAGE)
    val owner = classLoader.loadClass(IVS_VIEW).requireSubtypeOf(ViewGroup::class.java)
    val carrying = owner.getDeclaredField("carryOnDraw")
        .requireField(android.view.ViewTreeObserver.OnPreDrawListener::class.java, receiver = owner).apply { isAccessible = true }
    val bridge = owner.getDeclaredField("surfaceBridge")
        .requireField(classLoader.loadClass("com.twitchrn.player.PlaybackSurfaceBridge"), receiver = owner).apply { isAccessible = true }
    fun View.testId() = (if (tagKey != 0) getTag(tagKey) as? String else null) ?: tag as? String
    fun View.atRest() = matrix.isIdentity && animation == null && alpha == 1f
    fun View.staleIn(container: View) =
        atRest() && staleCornerFrame(container.width, container.height, x, y, width, height)

    fun candidate(player: ViewGroup): View? {
        if (!player.isShown || player.resources.configuration.orientation != Configuration.ORIENTATION_PORTRAIT ||
            player.testId() != "video-player" || !player.atRest() || player.childCount != 1 ||
            carrying.get(player) != null || bridge.get(player) != null) return null
        val layer = player.parent as? View ?: return null
        val clip = layer.parent as? View ?: return null
        if (layer.testId() != "theatre-video-zoom-video-layer" || clip.testId() != "theatre-video-zoom-clip" ||
            !layer.atRest() || !clip.atRest() || layer.width != player.rootView.width ||
            layer.width != clip.width || layer.height != clip.height) return null
        val texture = player.getChildAt(0) as? TextureView ?: return null
        if (!texture.isShown || !texture.atRest()) return null
        if (player.staleIn(layer)) return player
        return texture.takeIf { player.width == layer.width && player.height == layer.height && it.staleIn(player) }
    }

    // Wait out RN transitions. Re-measure the IVS container, letting Twitch
    // compute its own surface fit, resize mode and centering. Never resize a texture directly.
    val pending = java.util.WeakHashMap<View, Boolean>()
    fun schedule(player: ViewGroup) {
        if (pending.containsKey(player)) return
        val target = candidate(player) ?: return
        val parent = player.parent as View
        val w = parent.width
        val h = parent.height
        val targetWidth = target.width
        val targetHeight = target.height
        pending[player] = true
        player.postDelayed({
            try {
                if (player.parent !== parent || parent.width != w || parent.height != h ||
                    target.width != targetWidth || target.height != targetHeight ||
                    candidate(player) !== target) return@postDelayed
                player.forceLayout()
                player.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
                player.layout(0, 0, w, h)
                XposedBridge.log("NexAlloy Twitch: refit portrait player to ${w}x$h")
            } catch (error: RuntimeException) {
                XposedBridge.log(error)
            } finally {
                pending.remove(player)
            }
        }, 450)
    }
    val int = Int::class.javaPrimitiveType
    val args = arrayOf(Boolean::class.javaPrimitiveType, int, int, int, int)
    val layout = owner.getDeclaredMethod("onLayout", *args).requireSignature(*args, returns = Void.TYPE, static = false)
    layout.hookMethod {
        after { param -> if (!param.hasThrowable()) schedule(param.thisObject as ViewGroup) }
    }
}
