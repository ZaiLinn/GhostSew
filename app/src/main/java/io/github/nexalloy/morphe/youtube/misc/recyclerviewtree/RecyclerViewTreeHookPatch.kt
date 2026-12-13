package io.github.nexalloy.morphe.youtube.misc.recyclerviewtree

import android.support.v7.widget.RecyclerView
import io.github.nexalloy.morphe.youtube.misc.playservice.VersionCheck
import io.github.nexalloy.morphe.youtube.misc.playservice.is_21_49_or_greater
import io.github.nexalloy.patch
import io.github.nexalloy.scopedHook

private val recyclerViewTreeHooks = mutableListOf<(RecyclerView) -> Unit>()

fun addRecyclerViewTreeHook(hook: (recyclerView: RecyclerView) -> Unit) {
    recyclerViewTreeHooks.add(hook)
}

val recyclerViewTreeHook = patch {
    dependsOn(VersionCheck)
    if (is_21_49_or_greater) {
        // 21.49 can defer scroll listener registration. The binder already has the list
        // at construction time, before the first draw of the speed and quality menus.
        RecyclerViewTreeObserver2149Fingerprint.hookMethod {
            after {
                val recyclerView = it.args[1] as RecyclerView
                recyclerViewTreeHooks.forEach { hook ->
                    hook(recyclerView)
                }
            }
        }
    } else {
        RecyclerViewTreeObserverFingerprint.hookMethod(scopedHook(::RecyclerView_addOnScrollListener.member) {
            before {
                val recyclerView = it.thisObject as RecyclerView
                recyclerViewTreeHooks.forEach { hook ->
                    hook(recyclerView)
                }
            }
        })
    }
}
