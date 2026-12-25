package io.github.nexalloy.revanced.twitch

import android.content.res.Configuration
import android.view.View
import android.view.ViewGroup
import de.robv.android.xposed.XposedBridge
import io.github.nexalloy.hookMethod

internal const val THEATRE_CONTAINER =
    "tv.twitch.android.shared.ui.elements.draggable.ConstraintTheatreContainerView"
internal const val THEATRE_SIZE = "tv.twitch.android.util.Size"

internal data class MiniDock(val left: Int, val top: Int, val width: Int, val height: Int) {
    fun needsRedock(containerWidth: Int, containerHeight: Int, current: MiniDock): Boolean =
        containerWidth in 1 until containerHeight && width in 1 until containerWidth &&
            height in 1 until containerHeight && left > containerWidth - width && current == this
}

private fun View.dock(): MiniDock? {
    val params = layoutParams as? ViewGroup.MarginLayoutParams ?: return null
    return MiniDock(params.leftMargin, params.topMargin, params.width, params.height)
}

// 32.2.0 converts the saved percentage position to pixels before the portrait
// resize finishes. Its configuration callback only clamps the old Y coordinate.
// Reuse Twitch's own command once, after layout, so its drag state and margins agree.
internal fun installMiniPlayerRedock(loader: ClassLoader, draggableId: Int = 0) {
    val type = loader.loadClass(THEATRE_CONTAINER)
    val size = loader.loadClass(THEATRE_SIZE)
    val minimize = type.declaredMethods.single {
        it.returnType == Void.TYPE && it.parameterCount == 2 && it.parameterTypes[0] == size &&
            !it.parameterTypes[1].isPrimitive
    }
    var cachedDraggableId = draggableId
    val pendingByTheatre = java.util.WeakHashMap<View, Runnable>()
    minimize.hookMethod {
        after { param ->
            if (param.hasThrowable()) return@after
            val theatre = param.thisObject as View
            if (!theatre.isAttachedToWindow || theatre.width <= theatre.height) return@after
            val id = cachedDraggableId.takeIf { it != 0 }
                ?: theatre.resources.getIdentifier("rn_theatre_draggable", "id", TWITCH_PACKAGE)
                    .also { if (it != 0) cachedDraggableId = it }
            if (id == 0) return@after
            val child = theatre.findViewById<View>(id) ?: return@after
            if (child.parent !== theatre) return@after
            val dock = child.dock() ?: return@after
            if (dock.width <= 0 || dock.height <= 0) return@after
            pendingByTheatre.remove(theatre)?.run()
            val args = param.args.copyOf()
            val pending = object : View.OnLayoutChangeListener, View.OnAttachStateChangeListener, Runnable {
                override fun run() {
                    if (pendingByTheatre[theatre] === this) pendingByTheatre.remove(theatre)
                    theatre.removeOnLayoutChangeListener(this)
                    theatre.removeOnAttachStateChangeListener(this)
                    theatre.removeCallbacks(this)
                }

                override fun onViewAttachedToWindow(v: View) = Unit
                override fun onViewDetachedFromWindow(v: View) = run()

                override fun onLayoutChange(
                    v: View, l: Int, t: Int, r: Int, b: Int, oldL: Int, oldT: Int, oldR: Int, oldB: Int,
                ) {
                    if (v.width >= v.height || v.width != v.rootView.width ||
                        v.resources.configuration.orientation != Configuration.ORIENTATION_PORTRAIT) return
                    run()
                    v.post {
                        if (!v.isAttachedToWindow || !v.isShown || child.parent !== v ||
                            v.width != v.rootView.width || !v.matrix.isIdentity || !child.matrix.isIdentity ||
                            child.left != dock.left || child.top != dock.top ||
                            !dock.needsRedock(v.width, v.height, child.dock() ?: return@post)) return@post
                        runCatching { XposedBridge.invokeOriginalMethod(minimize, v, args) }
                            .onFailure { XposedBridge.log("GhostSew Twitch: mini player redock failed") }
                    }
                }
            }
            pendingByTheatre[theatre] = pending
            theatre.addOnAttachStateChangeListener(pending)
            theatre.addOnLayoutChangeListener(pending)
            theatre.postDelayed(pending, 2000) // Expire if the user stays in landscape.
        }
    }
}
