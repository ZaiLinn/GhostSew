package io.github.nexalloy.morphe.youtube.shared

import android.content.res.Resources
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import app.morphe.extension.shared.Utils
import io.github.nexalloy.hookMethod
import java.util.concurrent.ConcurrentHashMap

/** Cache both hits and misses. Keep only resource IDs and classifications, never views. */
internal class ResourceClassifier<T : Any>(private val classify: (Int) -> T) {
    private val results = ConcurrentHashMap<Any, T>()

    fun resolve(id: Any): T {
        results[id]?.let { return it }
        val result = classify(id as Int)
        return results.putIfAbsent(id, result) ?: result
    }
}

internal fun resourceEntryName(id: Int): String = try {
    Utils.getContext().resources.getResourceEntryName(id)
} catch (_: Resources.NotFoundException) {
    ""
}

private val layouts = ViewIdDispatcher()
private val searchLayouts = ResourceClassifier { id ->
    resourceEntryName(id).startsWith("action_bar_search_results_view_")
}
@Volatile private var onSearchLayout: ((View) -> Unit)? = null

private val installLayoutHook by lazy {
    LayoutInflater::class.java.getDeclaredMethod(
        "inflate", Int::class.javaPrimitiveType, ViewGroup::class.java
    ).hookMethod {
        after { param ->
            val id = param.args[0] ?: return@after
            val view = param.result as? View ?: return@after
            layouts.dispatch(id, view)
            val search = onSearchLayout ?: return@after
            if (searchLayouts.resolve(id)) search(view)
        }
    }
}

internal fun hookYouTubeLayout(id: Int, callback: (View) -> Unit) {
    if (layouts.register(id, callback)) installLayoutHook
}

internal fun hookYouTubeSearchLayouts(callback: (View) -> Unit) {
    onSearchLayout = callback
    installLayoutHook
}
