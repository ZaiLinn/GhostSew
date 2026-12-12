package io.github.nexalloy.morphe.youtube.shared

import android.view.View
import io.github.nexalloy.hookMethod
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean

internal class ViewIdDispatcher {
    private val callbacksById = ConcurrentHashMap<Any, CopyOnWriteArrayList<(View) -> Unit>>()

    fun register(id: Int, callback: (View) -> Unit): Boolean {
        if (id == 0) return false
        callbacksById.computeIfAbsent(id) { CopyOnWriteArrayList() }.add(callback)
        return true
    }

    // Xposed already boxed the integer in args. Reuse it on this global hook.
    fun dispatch(id: Any?, result: Any?) {
        if (id !is Int) return
        val view = result as? View ?: return
        val callbacks = callbacksById[id] ?: return
        for (i in 0 until callbacks.size) {
            callbacks[i](view)
        }
    }
}

private val youtubeViewIdDispatcher = ViewIdDispatcher()
private val youtubeViewIdHookInstalled = AtomicBoolean(false)

/**
 * Multiplexes global `View.findViewById(int)` hooks across YouTube patches into a single
 * Xposed callback with O(1) integer lookup.
 */
internal fun hookYouTubeViewById(id: Int, callback: (View) -> Unit) {
    if (!youtubeViewIdDispatcher.register(id, callback)) return
    if (youtubeViewIdHookInstalled.compareAndSet(false, true)) {
        View::class.java.getDeclaredMethod("findViewById", Int::class.javaPrimitiveType).hookMethod {
            after { param ->
                youtubeViewIdDispatcher.dispatch(param.args[0], param.result)
            }
        }
    }
}
