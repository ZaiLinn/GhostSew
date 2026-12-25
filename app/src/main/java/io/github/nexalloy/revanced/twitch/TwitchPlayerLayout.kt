package io.github.nexalloy.revanced.twitch

import android.animation.LayoutTransition
import android.app.Activity
import android.content.ContextWrapper
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.WindowInsets
import android.view.WindowManager.LayoutParams
import android.widget.EditText
import de.robv.android.xposed.XposedBridge
import io.github.nexalloy.requireField
import io.github.nexalloy.requireSignature
import io.github.nexalloy.requireSubtypeOf
import io.github.nexalloy.hookMethod
import io.github.nexalloy.patch
import kotlin.math.abs

internal const val IVS_VIEW = "com.twitchrn.player.TwitchIVSPlayerView"

internal const val THEATRE_FRAGMENT = "tv.twitch.android.feature.discovery.feed.rn.theatre.TwitchRNTheatreFragment"

// The system rotate transition scales the entire window, including the controls.
// Only borrow the default animation while the full-size theatre owns the window.
internal class TheatreAnimation {
    private var borrowed = false

    fun update(expanded: Boolean, current: Int): Int? {
        if (borrowed && current != LayoutParams.ROTATION_ANIMATION_CROSSFADE) borrowed = false
        if (expanded && current == LayoutParams.ROTATION_ANIMATION_ROTATE) {
            borrowed = true
            return LayoutParams.ROTATION_ANIMATION_CROSSFADE
        }
        if (!expanded && borrowed) {
            borrowed = false
            return LayoutParams.ROTATION_ANIMATION_ROTATE
        }
        return null
    }
}

private fun bindTheatreAnimation(drag: View) {
    val activity = generateSequence(drag.context) { (it as? ContextWrapper)?.baseContext }
        .filterIsInstance<Activity>().firstOrNull() ?: return
    if (activity.javaClass.name != VIEWER_LANDING) return
    val state = TheatreAnimation()
    fun sync(expanded: Boolean) {
        val window = activity.window
        val params = window.attributes
        val next = state.update(expanded, params.rotationAnimation) ?: return
        params.rotationAnimation = next
        window.attributes = params
    }
    fun expanded(): Boolean {
        val lp = drag.layoutParams ?: return false
        return drag.isAttachedToWindow && drag.isShown &&
            lp.width == ViewGroup.LayoutParams.MATCH_PARENT &&
            lp.height == ViewGroup.LayoutParams.MATCH_PARENT
    }
    drag.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> sync(expanded()) }
    drag.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(v: View) = sync(expanded())
        override fun onViewDetachedFromWindow(v: View) = sync(false)
    })
    sync(expanded())
}

// A fitted or cropped stream fills at least one axis. A stale corner frame
// leaves both axes short by the same proportion, without any centering.
internal fun staleCornerFrame(w: Int, h: Int, x: Float, y: Float, childW: Int, childH: Int): Boolean {
    if (w <= 0 || h <= 0 || abs(x) > 1f || abs(y) > 1f) return false
    if (abs(h - w * 9f / 16f) > 2f) return false
    val sx = childW.toFloat() / w
    val sy = childH.toFloat() / h
    return sx in 0.4f..0.8f && sy in 0.4f..0.8f && abs(sx - sy) < 0.01f
}

// Test the full-width viewport, not the fitted texture inside it. A 16:9
// stream in a collapsed 2376 x 284 viewport is correctly fitted at 504 x 284.
internal fun staleLandscapeViewport(
    windowWidth: Int, windowHeight: Int, left: Int, top: Int, width: Int, height: Int,
): Boolean = windowWidth > windowHeight && windowHeight > 0 && left == 0 && top == 0 &&
    width == windowWidth && height > 0 && (height < windowHeight / 2 ||
        (height > windowHeight && abs(height - width * 9f / 16f) <= 1f))

// During the last portrait Fabric commit the chat wrapper is taller than
// both the window and IVS. It must not prevent fitting the video itself.
internal fun oversizedLandscapePlayer(
    windowWidth: Int, windowHeight: Int, left: Int, top: Int, width: Int, height: Int,
) = height > windowHeight && staleLandscapeViewport(windowWidth, windowHeight, left, top, width, height)

internal fun fitsLandscapeStrip(
    viewportWidth: Int, viewportHeight: Int, left: Int, top: Int, width: Int, height: Int,
): Boolean = width in 1..viewportWidth && top == 0 && height == viewportHeight &&
    abs(2 * left + width - viewportWidth) <= 1

// A rotation can publish the portrait or intermediate height before Fabric
// finishes mounting the controls. Anchor to the expanded landscape window.
internal fun controlOffsetBeforeDraw(
    windowWidth: Int, windowHeight: Int, overlayWidth: Int, overlayTop: Int,
    buttonTop: Int, buttonBottom: Int, playPause: Boolean, bottomControl: Boolean, edgeInset: Float,
): Float? {
    if (windowWidth <= windowHeight || windowHeight <= 0 || overlayWidth != windowWidth ||
        overlayTop != 0 || buttonBottom <= buttonTop) return null
    val center = (buttonTop + buttonBottom) * 0.5f
    return when {
        playPause -> windowHeight * 0.5f - center
        bottomControl -> windowHeight - edgeInset - center
        else -> null
    }
}

// Fabric can flatten both rows onto the same baseline when the metadata
// band consumes the collapsed viewport. Negative tops then belong to the
// bottom row except for the centered play button.
internal fun landscapeControlOffset(
    originalHeight: Int, targetHeight: Int, top: Int, bottom: Int,
    playPause: Boolean, bottomControl: Boolean, edgeInset: Float,
): Float {
    val delta = targetHeight - originalHeight
    val center = (top + bottom) * 0.5f
    return when {
        playPause -> targetHeight * 0.5f - center
        originalHeight < 2 * edgeInset ->
            if (top < 0 || bottomControl) targetHeight - edgeInset - center else 0f
        bottomControl || top >= originalHeight * 0.60f -> delta.toFloat()
        center >= originalHeight * 0.30f && center < originalHeight * 0.60f -> delta * 0.5f
        else -> 0f
    }
}

// Coalesce configuration, Fabric and Android layout notifications into one
// check before drawing. A later Fabric commit can replace the first correction.
internal class RotationChecks {
    private var queued = false
    private var remaining = 3

    fun enqueue(): Boolean {
        if (queued || remaining == 0) return false
        queued = true
        return true
    }

    fun begin(): Boolean {
        if (!queued) return false
        queued = false
        return remaining > 0
    }

    fun corrected() { remaining-- }

    fun close() {
        queued = false
        remaining = 0
    }
}

internal fun shouldStartLandscapeRotation(
    previousOrientation: Int?, newOrientation: Int, hasStaleViewport: Boolean,
): Boolean = newOrientation == Configuration.ORIENTATION_LANDSCAPE &&
    (previousOrientation != Configuration.ORIENTATION_LANDSCAPE || hasStaleViewport)

internal val TwitchFixPlayerLayout = patch(
    "Fix shrunken portrait video",
    "Refit a shrunken portrait video or a landscape player stuck in a short strip after rotation.",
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

    // Configuration can arrive before the first landscape layout. Inspect only
    // the expanded theatre, after rotation, even if IVS never gets another onLayout.
    val draggableId = appContext.resources.getIdentifier("rn_theatre_draggable", "id", TWITCH_PACKAGE)
    val hostId = appContext.resources.getIdentifier("fullscreen_layout", "id", TWITCH_PACKAGE)
    fun findTagged(group: ViewGroup, id: String): ViewGroup? {
        if (group.testId() == id) return group
        for (i in 0 until group.childCount) {
            val child = group.getChildAt(i) as? ViewGroup ?: continue
            if (child.visibility == View.VISIBLE) findTagged(child, id)?.let { return it }
        }
        return null
    }

    fun landscapePath(theatre: ViewGroup): List<View>? {
        if (!theatre.isAttachedToWindow || !theatre.isShown ||
            theatre.resources.configuration.orientation != Configuration.ORIENTATION_LANDSCAPE) return null
        val root = theatre.rootView
        val host = theatre.parent as? View ?: return null
        if (host.id != hostId || root.width <= root.height || !host.atRest() ||
            host.width != root.width || host.height != root.height) return null
        val insets = root.rootWindowInsets ?: return null
        if (Build.VERSION.SDK_INT >= 30 && insets.isVisible(WindowInsets.Type.ime())) return null
        val drag = theatre.findViewById<ViewGroup>(draggableId) ?: return null
        if (drag.parent !== theatre || drag.layoutParams.height != ViewGroup.LayoutParams.MATCH_PARENT ||
            drag.layoutParams.width != ViewGroup.LayoutParams.MATCH_PARENT || drag.findFocus() is EditText) return null
        val ivs = findTagged(drag, "video-player") ?: return null
        if (!owner.isInstance(ivs)) return null
        if (oversizedLandscapePlayer(root.width, root.height, ivs.left, ivs.top, ivs.width, ivs.height) &&
            drag.width == root.width && drag.height == root.height && ivs.atRest() && drag.atRest()) {
            // Only fit IVS here. The portrait chat wrapper and controls will be
            // replaced by the incoming landscape commit.
            return listOf(ivs)
        }
        val clip = findTagged(drag, "theatre-video-zoom-clip") ?: return null
        if (!staleLandscapeViewport(root.width, root.height, clip.left, clip.top, clip.width, clip.height)) return null
        val player = ivs
        if (carrying.get(player) != null || bridge.get(player) != null) return null
        val path = generateSequence<View>(player) { it.parent as? View }.takeWhile { it !== host }.toList()
        if (clip !in path || path.lastOrNull() !== theatre || path.any { !it.atRest() }) return null
        if (!fitsLandscapeStrip(clip.width, clip.height, player.left, player.top, player.width, player.height)) return null
        if (path.drop(1).any { it.left != 0 || it.top != 0 || it.width != root.width ||
                (it.height != clip.height && it.height != root.height) }) return null
        return path
    }

    // Twitch 32.2.0's TwitchIVSPlayerView.onMeasure reads getWidth()/getHeight()
    // after super.onMeasure to update its child TextureView's LayoutParams.
    // Run bounded follow-up passes once layout updates getWidth()/getHeight() so
    // the TextureView measures and centers at the new dimensions on the same frame.
    fun refitView(view: View, width: Int, height: Int, isIvsPlayer: Boolean) {
        val wSpec = View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY)
        val hSpec = View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY)
        view.forceLayout()
        view.measure(wSpec, hSpec)
        view.layout(0, 0, width, height)
        if (!isIvsPlayer || view !is ViewGroup) return
        repeat(2) {
            val child = if (view.childCount == 1) view.getChildAt(0) else null
            val childLp = child?.layoutParams
            val childMismatch = child != null && childLp != null &&
                ((childLp.width > 0 && child.measuredWidth != childLp.width) ||
                    (childLp.height > 0 && child.measuredHeight != childLp.height))
            if (it == 1 && !view.isLayoutRequested && !childMismatch) return
            view.forceLayout()
            view.measure(wSpec, hSpec)
            view.layout(0, 0, width, height)
        }
    }

    // Only remeasure the mis-sized branches leading to IVS and the controls.
    // Leave the video texture, chat rows and unrelated siblings to their owners.
    fun refitViewport(path: List<View>, width: Int, oldHeight: Int, height: Int) {
        val theatre = path.last() as ViewGroup
        val targets = path.asReversed().toMutableSet()
        if (path.size > 1) for (id in listOf("player-controls-overlay", "player-controls-tap-layer")) {
            val control = findTagged(theatre, id) ?: continue
            val branch = generateSequence<View>(control) { it.parent as? View }
                .takeWhile { it !in targets }.toList()
            if (branch.all { it.atRest() && it.left == 0 && it.top == 0 && it.width == width &&
                    (it.height == oldHeight || it.height == height) }) targets.addAll(branch.asReversed())
        }
        for (view in targets) {
            if (!view.isAttachedToWindow || view.height != oldHeight) continue
            refitView(view, width, height, owner.isInstance(view))
        }
    }

    class Rotation(val theatre: ViewGroup, val root: View, val onClose: (Rotation) -> Unit) :
        ViewTreeObserver.OnPreDrawListener, ViewTreeObserver.OnGlobalLayoutListener,
        View.OnAttachStateChangeListener, Runnable {
        private val observer = theatre.viewTreeObserver
        private val checks = RotationChecks()
        private var fitting = false
        private var requestedRemeasure = false
        private var paused: LayoutTransition? = null

        private fun resumeDockAnimation() {
            paused?.enableTransitionType(LayoutTransition.CHANGING)
            paused = null
        }

        fun start() {
            // Twitch animates the draggable between its portrait and landscape
            // bounds. Fabric otherwise measures against intermediate heights.
            val drag = theatre.findViewById<View>(draggableId)
            val transition = theatre.layoutTransition
            if (drag?.layoutParams?.width == ViewGroup.LayoutParams.MATCH_PARENT &&
                drag.layoutParams.height == ViewGroup.LayoutParams.MATCH_PARENT &&
                transition?.isTransitionTypeEnabled(LayoutTransition.CHANGING) == true) {
                paused = transition
                transition.disableTransitionType(LayoutTransition.CHANGING)
            }
            theatre.addOnAttachStateChangeListener(this)
            observer.addOnGlobalLayoutListener(this)
            enqueue()
            theatre.postDelayed(this, 1200) // Cleanup only. Never wait to fix a frame.
        }

        fun enqueue() {
            if (!fitting && observer.isAlive && checks.enqueue()) observer.addOnPreDrawListener(this)
        }

        override fun onGlobalLayout() = enqueue()

        override fun onPreDraw(): Boolean {
            if (observer.isAlive) observer.removeOnPreDrawListener(this)
            if (!checks.begin()) return true
            if (!observer.isAlive || theatre.viewTreeObserver !== observer || theatre.rootView !== root ||
                theatre.resources.configuration.orientation != Configuration.ORIENTATION_LANDSCAPE) {
                run()
                return true
            }
            try {
                if (root.width > root.height && theatre.width == root.width && theatre.height == root.height) {
                    resumeDockAnimation()
                }
                val path = landscapePath(theatre) ?: return true
                fitting = true
                checks.corrected()
                refitViewport(path, root.width, path.first().height, root.height)
                // Let the native hierarchy reconcile its cached measurements on
                // the next layout without holding the corrected frame back.
                if (path.size > 1 && !requestedRemeasure) {
                    requestedRemeasure = true
                    path.asReversed().takeWhile { it.testId() != "theatre-video-zoom-clip" }
                        .forEach { it.forceLayout() }
                    theatre.requestLayout()
                }
            } catch (error: RuntimeException) {
                run()
                XposedBridge.log("GhostSew Twitch: landscape refit failed (${error.javaClass.simpleName})")
            } finally {
                fitting = false
            }
            return true
        }

        override fun onViewAttachedToWindow(v: View) = Unit
        override fun onViewDetachedFromWindow(v: View) = run()

        override fun run() {
            resumeDockAnimation()
            checks.close()
            theatre.removeCallbacks(this)
            theatre.removeOnAttachStateChangeListener(this)
            if (observer.isAlive) {
                observer.removeOnGlobalLayoutListener(this)
                observer.removeOnPreDrawListener(this)
            }
            onClose(this)
        }
    }

    runCatching { installMiniPlayerRedock(classLoader, draggableId) }.onFailure {
        XposedBridge.log("GhostSew Twitch: mini player redock unavailable")
    }

    val rotations = mutableMapOf<View, Rotation>()
    val lastOrientations = java.util.WeakHashMap<View, Int>()
    if (draggableId != 0 && hostId != 0) {
        classLoader.loadClass(THEATRE_FRAGMENT)
            .getDeclaredMethod("onViewCreated", View::class.java, Bundle::class.java).hookMethod {
                after { param ->
                    if (param.hasThrowable()) return@after
                    (param.args[0] as View).findViewById<View>(draggableId)?.let(::bindTheatreAnimation)
                }
            }
        val container = classLoader.loadClass(THEATRE_CONTAINER)
        container.getDeclaredMethod("onConfigurationChanged", Configuration::class.java).hookMethod {
            after { param ->
                val theatre = param.thisObject as ViewGroup
                val root = theatre.rootView
                if (param.hasThrowable()) {
                    rotations[root]?.run()
                    return@after
                }
                val config = param.args[0] as Configuration
                val previous = lastOrientations.put(theatre, config.orientation)
                if (config.orientation != Configuration.ORIENTATION_LANDSCAPE ||
                    !theatre.isAttachedToWindow) {
                    rotations[root]?.run()
                    return@after
                }
                if (!shouldStartLandscapeRotation(previous, config.orientation, landscapePath(theatre) != null)) {
                    return@after
                }
                rotations[root]?.run()
                val rotation = Rotation(theatre, root) { if (rotations[root] === it) rotations.remove(root) }
                rotations[root] = rotation
                rotation.start()
            }
        }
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
                refitView(player, w, h, isIvsPlayer = true)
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
        after { param ->
            if (param.hasThrowable()) return@after
            val player = param.thisObject as ViewGroup
            if (player.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE) {
                // Fabric may lay out IVS directly without a global layout pass.
                if (rotations.isNotEmpty()) rotations[player.rootView]?.enqueue()
            } else {
                schedule(player)
            }
        }
    }
}
