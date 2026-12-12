/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5805
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package io.github.nexalloy.morphe.reddit.layout.volumekeys

import android.app.Activity
import android.view.KeyEvent
import android.view.View
import app.morphe.extension.reddit.patches.VolumeKeyNavigationPatch
import app.morphe.extension.reddit.patches.VolumeKeyNavigationPatch.CommentList
import app.morphe.extension.reddit.patches.VolumeKeyNavigationPatch.FeedListStateHolder
import app.morphe.extension.reddit.patches.VolumeKeyNavigationPatch.LazyListItem
import app.morphe.extension.reddit.patches.VolumeKeyNavigationPatch.LazyListState
import app.morphe.extension.reddit.patches.VolumeKeyNavigationPatch.PagerScreen
import app.morphe.extension.reddit.patches.VolumeKeyNavigationPatch.ScrollRequester
import io.github.nexalloy.HookDsl
import io.github.nexalloy.IScopedHookCallback
import io.github.nexalloy.morphe.reddit.misc.settings.SettingsHook
import io.github.nexalloy.morphe.setExtensionIsPatchIncluded
import io.github.nexalloy.patch
import io.github.nexalloy.scopedHook
import java.lang.ref.WeakReference
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.util.Collections

/**
 * Shared reflection bindings for Compose LazyListState, initialized by [RedditVolumeKeyNavigation]
 * and reused by Snap feed scrolling for custom feed states.
 */
internal class LazyListAccess(
    private val requestScrollToItemMethod: Method,
    private val layoutInfoMethod: Method,
    private val viewportStartField: Field,
    private val visibleItemsField: Field,
    private val itemOffsetField: Field,
    private val itemIndexField: Field,
    private val itemSizeField: Field,
) {
    fun wrapState(rawState: Any): LazyListState {
        val stateRef = WeakReference(rawState)
        return object : LazyListState {
            override fun patch_requestScrollToItem(index: Int, scrollOffset: Int) {
                val target = stateRef.get() ?: return
                requestScrollToItemMethod.invoke(target, index, scrollOffset)
            }

            override fun patch_getVisibleItems(): List<*> {
                val target = stateRef.get() ?: return emptyList<Any>()
                val layoutInfo = layoutInfoMethod.invoke(target) ?: return emptyList<Any>()
                val rawItems = visibleItemsField.get(layoutInfo) as? List<*> ?: return emptyList<Any>()
                if (rawItems.isEmpty()) return emptyList<Any>()
                val wrapped = ArrayList<LazyListItem>(rawItems.size)
                for (rawItem in rawItems) {
                    if (rawItem != null) {
                        wrapped.add(wrapItem(rawItem))
                    }
                }
                return wrapped
            }

            override fun patch_getViewportStart(): Int {
                val target = stateRef.get() ?: return 0
                val layoutInfo = layoutInfoMethod.invoke(target) ?: return 0
                return viewportStartField.getInt(layoutInfo)
            }

            override fun patch_getRawState(): Any? = stateRef.get()
        }
    }

    private fun wrapItem(rawItem: Any): LazyListItem = object : LazyListItem {
        override fun patch_getIndex(): Int = itemIndexField.getInt(rawItem)
        override fun patch_getOffset(): Int = itemOffsetField.getInt(rawItem)
        override fun patch_getSize(): Int = itemSizeField.getInt(rawItem)
    }
}

@Volatile
internal var sharedLazyListAccess: LazyListAccess? = null
    private set

/**
 * Port of Morphe's `Volume key navigation` patch (#5805).
 */
val RedditVolumeKeyNavigation = patch(
    name = "Volume key navigation",
    description = "Uses the volume keys to move between posts on feeds and between top-level comments on a post.",
) {
    dependsOn(SettingsHook)

    AppCompatActivityDispatchKeyEventFingerprint.hookMethod {
        before {
            val activity = it.thisObject as? Activity ?: return@before
            val event = it.args[0] as? KeyEvent ?: return@before
            if (VolumeKeyNavigationPatch.dispatchKeyEvent(activity, event)) {
                it.result = true
            }
        }
    }

    // Comments: reuse the "next comment" jump. For the previous comment, intercept the
    // coroutine when above comments and reverse the candidate list on subList().
    val requestScrollToNextRoot = RequestScrollToNextRootFingerprint.method.apply { isAccessible = true }
    val scrollThis0Field = ::scrollToNextRootThis0Field.field.apply { isAccessible = true }
    val scrollStateField = ::scrollRequesterStateField.field.apply { isAccessible = true }
    val scrollFlowField = ::scrollStateFlowField.field.apply { isAccessible = true }
    val scrollPosField = ::scrollStatePositionField.field.apply { isAccessible = true }
    val flowGetValue = scrollFlowField.type.getMethod("getValue")
    val kotlinUnitClass = classLoader.loadClass("kotlin.Unit")
    val kotlinUnit = kotlinUnitClass.declaredFields
        .first { java.lang.reflect.Modifier.isStatic(it.modifiers) && it.type == kotlinUnitClass }
        .apply { isAccessible = true }
        .get(null)

    ScrollRequesterConstructorFingerprint.hookMethod {
        after {
            if (it.hasThrowable()) return@after
            val requester = it.thisObject ?: return@after
            val ref = WeakReference(requester)
            VolumeKeyNavigationPatch.onScrollRequesterCreated(object : ScrollRequester {
                override fun patch_getScrollState(): Any? = ref.get()?.let(scrollStateField::get)
                override fun patch_requestScrollToNextRoot() {
                    ref.get()?.let { target -> requestScrollToNextRoot.invoke(target, true) }
                }
            })
        }
    }

    val subListMethods = buildList<Method> {
        fun addSubList(clazz: Class<*>) {
            runCatching {
                add(clazz.getDeclaredMethod("subList", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType))
            }
        }
        addSubList(ArrayList::class.java)
        addSubList(java.util.AbstractList::class.java)
        addSubList(Collections.unmodifiableList(emptyList<Any>()).javaClass)
        // Some builds rename the Kotlin list base class. Keep support when present.
        runCatching { classLoader.loadClass("kotlin.collections.AbstractList") }.getOrNull()?.let(::addSubList)
    }
    val subListHook: HookDsl<IScopedHookCallback>.() -> Unit = {
        after {
            if (innerDepth != 0 || it.hasThrowable()) return@after
            if (!VolumeKeyNavigationPatch.isPreviousCommentRequest()) return@after
            val allIds = it.thisObject as? List<*> ?: return@after
            val idsAfter = it.result as? List<*> ?: return@after
            it.result = VolumeKeyNavigationPatch.getRootCandidates(allIds, idsAfter)
        }
    }
    ScrollToNextRootFingerprint.hookMethod {
        before {
            if (!VolumeKeyNavigationPatch.isPreviousCommentRequest()) return@before
            val coroutine = it.thisObject ?: return@before
            val requester = scrollThis0Field.get(coroutine) ?: return@before
            val state = scrollStateField.get(requester) ?: return@before
            val flow = scrollFlowField.get(state) ?: return@before
            val value = flowGetValue.invoke(flow) ?: return@before
            val position = scrollPosField.getInt(value)
            if (VolumeKeyNavigationPatch.shouldSkipAboveComments(position)) {
                it.result = kotlinUnit
            }
        }
    }
    if (subListMethods.isNotEmpty()) {
        ScrollToNextRootFingerprint.hookMethod(
            scopedHook(*subListMethods.map { it to subListHook }.toTypedArray()),
        )
    }

    // Post pager: the selected post id and the pager view.
    val selectedPostIdField = ::pagerSelectedPostIdField.field.apply { isAccessible = true }
    val pagerView = ::pagerViewField.field.apply { isAccessible = true }
    PostDetailPagerScreenConstructorFingerprint.hookMethod {
        after {
            if (it.hasThrowable()) return@after
            val screen = it.thisObject ?: return@after
            val ref = WeakReference(screen)
            VolumeKeyNavigationPatch.onPagerScreenCreated(object : PagerScreen {
                override fun patch_getSelectedPostId(): String? = ref.get()?.let(selectedPostIdField::get) as? String
                override fun patch_getPagerView(): View? = ref.get()?.let(pagerView::get) as? View
            })
        }
    }

    // Comment lists: post id and scroll state.
    val paramsField = ::commentListParamsField.field.apply { isAccessible = true }
    val commentScrollField = ::commentListScrollStateField.field.apply { isAccessible = true }
    val postIdField = ::commentsParamsPostIdField.field.apply { isAccessible = true }
    CommentListConstructorFingerprint.hookMethod {
        after {
            if (it.hasThrowable()) return@after
            val list = it.thisObject ?: return@after
            val ref = WeakReference(list)
            VolumeKeyNavigationPatch.onCommentListCreated(object : CommentList {
                override fun patch_getPostId(): String? {
                    val params = ref.get()?.let(paramsField::get) ?: return null
                    return postIdField.get(params) as? String
                }

                override fun patch_getScrollState(): Any? = ref.get()?.let(commentScrollField::get)
            })
        }
    }

    // Feeds: list state, its layout info and the visible items.
    val isVisibleField = ::feedIsScreenVisibleField.field.apply { isAccessible = true }
    val offsetTopField = ::feedContentOffsetTopField.field.apply { isAccessible = true }
    val listStateField = ::feedListStateField.field.apply { isAccessible = true }
    val lazyAccess = LazyListAccess(
        requestScrollToItemMethod = LazyListRequestScrollToItemFingerprint.method.apply { isAccessible = true },
        layoutInfoMethod = ::lazyListLayoutInfoMethod.method.apply { isAccessible = true },
        viewportStartField = ::lazyListViewportStartField.field.apply { isAccessible = true },
        visibleItemsField = ::lazyListVisibleItemsField.field.apply { isAccessible = true },
        itemOffsetField = ::lazyListItemOffsetField.field.apply { isAccessible = true },
        itemIndexField = ::lazyListItemIndexField.field.apply { isAccessible = true },
        itemSizeField = ::lazyListItemSizeField.field.apply { isAccessible = true },
    )
    sharedLazyListAccess = lazyAccess

    FeedVisibleItemsFingerprint.hookMethod {
        before {
            val holder = it.thisObject ?: return@before
            val rawState = listStateField.get(holder) ?: return@before
            val wrappedState = lazyAccess.wrapState(rawState)
            val isVisible = isVisibleField.getBoolean(holder)
            val offsetTop = offsetTopField.getFloat(holder)
            VolumeKeyNavigationPatch.onFeedListState(object : FeedListStateHolder {
                override fun patch_isScreenVisible(): Boolean = isVisible
                override fun patch_getContentOffsetTop(): Float = offsetTop
                override fun patch_getListState(): Any = wrappedState
            })
        }
    }

    setExtensionIsPatchIncluded(VolumeKeyNavigationPatch::class.java)
}
