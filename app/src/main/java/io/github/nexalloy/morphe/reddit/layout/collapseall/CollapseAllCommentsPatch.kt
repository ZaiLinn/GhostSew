/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5217
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package io.github.nexalloy.morphe.reddit.layout.collapseall

import android.view.Choreographer
import app.morphe.extension.reddit.patches.CollapseAllCommentsPatch
import app.morphe.extension.reddit.patches.CollapseAllCommentsPatch.CollapseAllScope
import app.morphe.extension.reddit.settings.Settings
import app.morphe.extension.shared.Logger
import io.github.nexalloy.common.WeakHostAdapters
import io.github.nexalloy.hookMethod
import io.github.nexalloy.morphe.reddit.misc.settings.SettingsHook
import io.github.nexalloy.morphe.setExtensionIsPatchIncluded
import io.github.nexalloy.patch
import io.github.nexalloy.scopedHook
import io.github.nexalloy.singletonOf
import java.lang.ref.WeakReference
import java.lang.reflect.Constructor
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Proxy
import java.util.Collections
import java.util.WeakHashMap

/**
 * Compose group key of the added button. Any fixed value works.
 */
private const val BUTTON_GROUP_KEY = 0x0b1c0055

internal data class CommentSnapshot(
    val id: String,
    val depth: Int,
    val collapsed: Boolean,
)

internal data class CollapseAllPlan(
    val collapse: Boolean,
    val ids: List<String>,
)

/**
 * Pure planner used by both runtime collapse/expand and unit tests.
 * Collapses comments at `minDepth + scopeDepth`; if none are open at that depth,
 * expands all currently collapsed comments instead.
 */
internal fun planCollapseAllUpdate(
    comments: List<CommentSnapshot>,
    scopeDepth: Int,
): CollapseAllPlan? {
    if (comments.isEmpty()) return null
    val topDepth = comments.minOf { it.depth }
    val collapseDepth = topDepth + scopeDepth
    val toCollapse = ArrayList<String>()
    val toExpand = ArrayList<String>()
    for (comment in comments) {
        if (comment.collapsed) {
            toExpand.add(comment.id)
        } else if (comment.depth == collapseDepth) {
            toCollapse.add(comment.id)
        }
    }
    val collapse = toCollapse.isNotEmpty()
    val ids = if (collapse) toCollapse else toExpand
    if (ids.isEmpty()) return null
    return CollapseAllPlan(collapse = collapse, ids = ids)
}

private class RuntimeCommentTree(
    private val storeRef: WeakReference<Any>,
    private val stateField: Field,
    private val getLoadedState: Method,
    private val visibleIdsField: Field,
    private val getComment: Method,
    private val applyOperation: Method,
    private val collapseCtor: Constructor<*>,
    private val expandCtor: Constructor<*>,
    private val commentClass: Class<*>,
    private val getDepth: Method,
    private val getKindWithId: Method,
    private val getCollapsed: Method,
) {
    fun readComments(): List<CommentSnapshot> {
        val store = storeRef.get() ?: return emptyList()
        val state = stateField.get(store)
        val loaded = getLoadedState.invoke(null, state) ?: return emptyList()
        @Suppress("UNCHECKED_CAST")
        val ids = visibleIdsField.get(loaded) as? List<String> ?: return emptyList()
        val comments = ArrayList<CommentSnapshot>(ids.size)
        for (id in ids) {
            val item = getComment.invoke(store, id) ?: continue
            if (!commentClass.isInstance(item)) continue
            val kindWithId = getKindWithId.invoke(item) as? String ?: continue
            val depth = getDepth.invoke(item) as? Int ?: continue
            val collapsed = getCollapsed.invoke(item) as? Boolean ?: false
            comments.add(CommentSnapshot(id = kindWithId, depth = depth, collapsed = collapsed))
        }
        return comments
    }

    fun update(id: String, collapse: Boolean): Boolean {
        val store = storeRef.get() ?: return false
        val ctor = if (collapse) collapseCtor else expandCtor
        applyOperation.invoke(null, store, ctor.newInstance(id))
        return true
    }
}

private object CollapseAllCommentsRuntime {
    private val postCommentClicks: MutableSet<Any> =
        Collections.synchronizedSet(Collections.newSetFromMap(WeakHashMap()))

    @Volatile
    private var commentTreeRef = WeakReference<RuntimeCommentTree>(null)

    private var updatingComments = false

    fun registerPostCommentsClick(onClick: Any?) {
        if (onClick != null && Settings.COLLAPSE_ALL_COMMENTS.get()) {
            postCommentClicks.add(onClick)
        }
    }

    fun shouldShowButton(onClick: Any?): Boolean =
        onClick != null && Settings.COLLAPSE_ALL_COMMENTS.get() && postCommentClicks.contains(onClick)

    fun setCommentTree(tree: RuntimeCommentTree) {
        if (Settings.COLLAPSE_ALL_COMMENTS.get() && commentTreeRef.get() !== tree) {
            commentTreeRef = WeakReference(tree)
        }
    }

    fun onCollapseAllClick() {
        try {
            if (updatingComments) return
            val tree = commentTreeRef.get() ?: return
            val comments = tree.readComments()
            val scope: CollapseAllScope = Settings.COLLAPSE_ALL_COMMENTS_SCOPE.get()
            val scopeDepth = when (scope) {
                CollapseAllScope.TOP_COMMENTS -> 0
                CollapseAllScope.REPLIES -> 1
                CollapseAllScope.NESTED_REPLIES -> 2
            }
            val plan = planCollapseAllUpdate(comments, scopeDepth) ?: return

            Logger.printDebug {
                (if (plan.collapse) "Collapsing " else "Expanding ") + plan.ids.size + " comments"
            }

            updatingComments = true
            Choreographer.getInstance().postFrameCallback(object : Choreographer.FrameCallback {
                private var index = 0

                override fun doFrame(frameTimeNanos: Long) {
                    try {
                        if (commentTreeRef.get() === tree && Settings.COLLAPSE_ALL_COMMENTS.get() &&
                            tree.update(plan.ids[index++], plan.collapse) && index < plan.ids.size
                        ) {
                            Choreographer.getInstance().postFrameCallback(this)
                            return
                        }
                    } catch (ex: Exception) {
                        Logger.printException({ "CollapseAllComments doFrame failure" }, ex)
                    }
                    updatingComments = false
                }
            })
        } catch (ex: Exception) {
            updatingComments = false
            Logger.printException({ "onCollapseAllClick failure" }, ex)
        }
    }
}

/**
 * Creates a host-ClassLoader `kotlin.jvm.functions.Function0` proxy for the Collapse All button.
 *
 * Compose compares the action bar's `ActionBarAction` data class and click handler via
 * `Intrinsics.areEqual` on every recomposition (for example, after tapping Upvote in a post).
 * Handling `equals`, `hashCode`, and `toString` prevents `Proxy` from unboxing a `null` return
 * value into primitive `boolean`/`int` and crashing with `NullPointerException`.
 */
internal fun createCollapseAllClickProxy(
    classLoader: ClassLoader,
    function0Class: Class<*>,
    unitValue: Any?,
    onClick: () -> Unit,
): Any = Proxy.newProxyInstance(
    classLoader,
    arrayOf(function0Class),
) { proxy, method, args ->
    when (method.name) {
        "invoke" -> {
            onClick()
            unitValue
        }
        "equals" -> proxy === args?.firstOrNull()
        "hashCode" -> System.identityHashCode(proxy)
        "toString" -> "NexAlloyCollapseAllCommentsClick"
        else -> throw UnsupportedOperationException(method.toString())
    }
}

/**
 * Port of Morphe's `Collapse all comments` patch (#5217).
 *
 * Uses reflection and host-ClassLoader Function0 proxy to avoid cross-ClassLoader casts
 * against host `Comment` and `Function0` types at runtime.
 */
val RedditCollapseAllComments = patch(
    name = "Collapse all comments",
    description = "Shows a button next to the comment count of a post that collapses or expands all comments.",
) {
    dependsOn(SettingsHook)

    val installed = installOptionalCapability("collapse all comments") {
        // 1. Register post page comment button click handlers.
        PostActionBarFingerprint.hookMethod {
            before {
                CollapseAllCommentsRuntime.registerPostCommentsClick(it.args[2])
            }
        }

        // 2. Hook comment tree operations and expose collapse/expand via reflection.
        val stateField = ::commentTreeStateField.field.apply { isAccessible = true }
        val getLoadedState = ::commentTreeGetLoadedStateMethod.method.apply { isAccessible = true }
        val visibleIdsField = ::commentTreeVisibleIdsField.field.apply { isAccessible = true }
        val getComment = CommentTreeGetCommentFingerprint.method.apply { isAccessible = true }
        val applyOperation = CommentTreeApplyOperationFingerprint.method.apply { isAccessible = true }
        val collapseCtor = CollapseCommentOperationToStringFingerprint.declaredClass
            .getDeclaredConstructor(String::class.java)
            .apply { isAccessible = true }
        val expandCtor = ExpandCommentOperationToStringFingerprint.declaredClass
            .getDeclaredConstructor(String::class.java)
            .apply { isAccessible = true }

        val commentClass = classLoader.loadClass("com.reddit.domain.model.Comment")
        val getDepth = commentClass.getMethod("getDepth")
        val getKindWithId = commentClass.getMethod("getKindWithId")
        val getCollapsed = commentClass.getMethod("getCollapsed")

        val treeAdapters = WeakHostAdapters { storeRef ->
            RuntimeCommentTree(
                storeRef = storeRef,
                stateField = stateField,
                getLoadedState = getLoadedState,
                visibleIdsField = visibleIdsField,
                getComment = getComment,
                applyOperation = applyOperation,
                collapseCtor = collapseCtor,
                expandCtor = expandCtor,
                commentClass = commentClass,
                getDepth = getDepth,
                getKindWithId = getKindWithId,
                getCollapsed = getCollapsed,
            )
        }
        applyOperation.hookMethod {
            before {
                val store = it.args[0] ?: return@before
                if (!Settings.COLLAPSE_ALL_COMMENTS.get()) return@before
                CollapseAllCommentsRuntime.setCommentTree(treeAdapters[store])
            }
        }

        // 3. Draw the Collapse All button right after the post page comment button.
        val startGroup = ::actionBarStartGroupMethod.method.apply { isAccessible = true }
        val weightedSpacer = ::actionBarWeightedSpacerMethod.method.apply { isAccessible = true }
        val endGroup = ::actionBarEndGroupMethod.method.apply { isAccessible = true }
        val widthModifier = ::actionBarWidthModifierMethod.method.apply { isAccessible = true }
        val spacer = ::actionBarSpacerMethod.method.apply { isAccessible = true }
        val emptyModifier = ::emptyModifierField.field.apply { isAccessible = true }.get(null)

        val actionConstructor = ActionBarActionConstructorFingerprint.constructor.apply { isAccessible = true }
        val onClickField = ::actionBarActionOnClickField.field.apply { isAccessible = true }
        val labelType = actionConstructor.parameterTypes[1]

        val iconConstructor = IconConstructorFingerprint.constructor.apply { isAccessible = true }
        val iconFlagField = ::iconFlagField.field.apply { isAccessible = true }
        val iconSizeField = ::iconSizeField.field.apply { isAccessible = true }

        val hostFunction0 = classLoader.loadClass("kotlin.jvm.functions.Function0")
        val hostUnit = classLoader.loadClass("kotlin.Unit").singletonOf()
        val collapseAllClickProxy = createCollapseAllClickProxy(
            classLoader = classLoader,
            function0Class = hostFunction0,
            unitValue = hostUnit,
            onClick = CollapseAllCommentsRuntime::onCollapseAllClick,
        )

        val weightedRowCaller = ActionBarCommentButtonGroupFingerprint.method
        val callers = ::drawCommentButtonCallers.dexMethodList.map { it.toMethod() }
        val callees = ::drawCommentButtonCallees.dexMethodList.map { it.toMethod().apply { isAccessible = true } }
        check(callers.size == callees.size && callers.isNotEmpty())

        callers.zip(callees).distinct().forEach { (caller, drawButton) ->
            val isWeightedRow = caller == weightedRowCaller
            val parameterTypes = drawButton.parameterTypes
            val composerIndex = parameterTypes.indexOfLast { !it.isPrimitive }
            check(composerIndex >= 0)
            val changedIndex = composerIndex + 1

            caller.hookMethod(scopedHook(drawButton) {
                after {
                    if (innerDepth != 0 || it.hasThrowable()) return@after
                    val composer = it.args[composerIndex] ?: return@after
                    startGroup.invoke(composer, BUTTON_GROUP_KEY)
                    try {
                        val originalAction = it.args[0]
                        val onClick = originalAction?.let(onClickField::get)
                        if (CollapseAllCommentsRuntime.shouldShowButton(onClick)) {
                            if (isWeightedRow) {
                                weightedSpacer.invoke(null, composer, 0)
                            } else {
                                val sizedModifier = widthModifier.invoke(null, emptyModifier, ACTION_BAR_BUTTON_SPACING)
                                spacer.invoke(null, composer, sizedModifier)
                            }

                            val newAction = actionConstructor.newInstance(
                                CollapseAllCommentsPatch.getCollapseAllDescription(),
                                null,
                                null,
                                true,
                                collapseAllClickProxy,
                                0L,
                                6,
                            )

                            val originalIcon = it.args[1] ?: return@after
                            val newIcon = iconConstructor.newInstance(
                                iconSizeField.getLong(originalIcon),
                                CollapseAllCommentsPatch.getCollapseAllIcon(),
                                iconFlagField.getBoolean(originalIcon),
                            )

                            val drawArgs = Array<Any?>(it.args.size) { index ->
                                when {
                                    index == 0 -> newAction
                                    index == 1 -> newIcon
                                    index == changedIndex -> 0
                                    parameterTypes[index] == labelType -> null
                                    else -> it.args[index]
                                }
                            }
                            drawButton.invoke(null, *drawArgs)
                        }
                    } finally {
                        endGroup.invoke(composer, false)
                    }
                }
            })
        }
    }

    if (installed) {
        setExtensionIsPatchIncluded(CollapseAllCommentsPatch::class.java)
    }
}
