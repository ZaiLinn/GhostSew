package io.github.nexalloy.morphe.reddit.layout.post

import app.morphe.extension.reddit.patches.FlipPostActionBarPatch
import app.morphe.extension.reddit.patches.FlipPostActionBarPatch.RowArrangement
import app.morphe.extension.reddit.patches.ShowViewCountPatch
import app.morphe.extension.reddit.settings.Settings
import io.github.nexalloy.HookDsl
import io.github.nexalloy.IScopedHookCallback
import io.github.nexalloy.hookMethod
import io.github.nexalloy.morphe.reddit.misc.flag.hookRedditFeatureFlag
import io.github.nexalloy.morphe.setExtensionIsPatchIncluded
import io.github.nexalloy.patch
import io.github.nexalloy.scopedHook
import java.lang.reflect.Member
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.lang.reflect.Proxy

internal const val MOVED_VOTE_EXTRA = "redditMovedVote"

/**
 * Creates a host-ClassLoader proxy implementing Compose's `Arrangement.Horizontal`.
 *
 * Compose's `RowMeasurePolicy` invokes both `arrange(...)` and the interface's default
 * spacing method (`()F`, returning `0f`), as well as `Object` methods during recomposition.
 */
internal fun createRowArrangementProxy(
    classLoader: ClassLoader,
    arrangementInterface: Class<*>,
    arrange: Method,
    delegate: RowArrangement,
): Any = createRowArrangementProxy(
    classLoader = classLoader,
    arrangementInterface = arrangementInterface,
    arrange = arrange,
    toStringValue = delegate.toString(),
    onArrange = { totalSize, sizes, rightToLeft, outPositions ->
        delegate.arrange(totalSize, sizes, rightToLeft, outPositions)
    },
)

internal fun createRowArrangementProxy(
    classLoader: ClassLoader,
    arrangementInterface: Class<*>,
    arrange: Method,
    toStringValue: String,
    onArrange: (totalSize: Int, sizes: IntArray, rightToLeft: Boolean, outPositions: IntArray) -> Unit,
): Any = Proxy.newProxyInstance(classLoader, arrayOf(arrangementInterface)) { proxy, method, args ->
    when {
        method == arrange -> {
            onArrange(
                args[1] as Int,
                args[2] as IntArray,
                (args[3] as? Enum<*>)?.name == "Rtl",
                args[4] as IntArray,
            )
            null
        }

        method.parameterCount == 0 && method.returnType == java.lang.Float.TYPE -> 0f
        method.name == "equals" -> proxy === args?.firstOrNull()
        method.name == "hashCode" -> System.identityHashCode(proxy)
        method.name == "toString" -> toStringValue
        else -> throw UnsupportedOperationException(method.toString())
    }
}

/**
 * Consumes saved moved vote-button args at most once per action-bar composition so
 * subsequent button calls (Collapse All, Repost, Share, Mod) do not render duplicate votes.
 */
internal inline fun consumeMovedVoteArgs(
    readExtra: () -> Any?,
    clearExtra: () -> Unit,
    hideVoteButtons: () -> Boolean,
    composer: () -> Any?,
    invokeVote: (Array<Any?>) -> Unit,
): Boolean {
    @Suppress("UNCHECKED_CAST")
    val voteArgs = readExtra() as? Array<Any?> ?: return false
    clearExtra()
    if (!hideVoteButtons()) {
        voteArgs[2] = null
        voteArgs[3] = composer()
        voteArgs[4] = 0
        invokeVote(voteArgs)
        return true
    }
    return false
}

val RedditCustomizePostLayout = patch(
    name = "Customize post layout",
    description = "Controls post view counts and the order of the vote and comment buttons.",
) {
    val arrange = ArrangementHorizontalArrangeFingerprint.method
    val arrangementInterface = arrange.declaringClass
    val actionBar = PostActionBarRowFingerprint.method
    val vote = ::composePostVoteButtons.method.apply { isAccessible = true }
    val comment = ::composePostCommentButton.method
    val buttonsRow = ::composePostButtonsRow.method
    val commentRow = ::composePostCommentRow.method
    check(Modifier.isStatic(vote.modifiers))
    check(buttonsRow.parameterTypes[0].isAssignableFrom(arrangementInterface))
    check(commentRow.parameterTypes[0].isAssignableFrom(arrangementInterface))

    val buttonsArrangement by lazy {
        createRowArrangementProxy(
            classLoader = classLoader,
            arrangementInterface = arrangementInterface,
            arrange = arrange,
            delegate = FlipPostActionBarPatch.getButtonsRowArrangement(null) as RowArrangement,
        )
    }
    val commentArrangement by lazy {
        createRowArrangementProxy(
            classLoader = classLoader,
            arrangementInterface = arrangementInterface,
            arrange = arrange,
            delegate = FlipPostActionBarPatch.getCommentRowArrangement(null) as RowArrangement,
        )
    }
    val actionBarHooks = mutableListOf<Pair<Member, HookDsl<IScopedHookCallback>.() -> Unit>>(
        vote to {
            before {
                if (innerDepth == 0 && FlipPostActionBarPatch.moveVoteButtons()) {
                    outerParam.setObjectExtra(MOVED_VOTE_EXTRA, it.args.copyOf())
                    it.result = null
                }
            }
        },
        comment to {
            before {
                if (innerDepth != 0) return@before
                consumeMovedVoteArgs(
                    readExtra = { outerParam.getObjectExtra(MOVED_VOTE_EXTRA) },
                    clearExtra = { outerParam.setObjectExtra(MOVED_VOTE_EXTRA, null) },
                    hideVoteButtons = { Settings.HIDE_POST_VOTE_BUTTONS.get() },
                    composer = { it.args[6] },
                ) { voteArgs ->
                    vote.invoke(null, *voteArgs)
                }
            }
        },
    )
    val replaceArrangement: (Boolean) -> Any = { isComment ->
        if (isComment) commentArrangement else buttonsArrangement
    }
    if (buttonsRow == commentRow) {
        actionBarHooks += buttonsRow to {
            before {
                if (innerDepth == 0 && FlipPostActionBarPatch.moveVoteButtons()) {
                    val isComment = outerParam.getObjectExtra("redditActionBarRow") == true
                    it.args[0] = replaceArrangement(isComment)
                    outerParam.setObjectExtra("redditActionBarRow", true)
                }
            }
        }
    } else {
        for ((row, isComment) in listOf(buttonsRow to false, commentRow to true)) {
            actionBarHooks += row to {
                before {
                    if (innerDepth == 0 && FlipPostActionBarPatch.moveVoteButtons()) {
                        it.args[0] = replaceArrangement(isComment)
                    }
                }
            }
        }
    }

    actionBar.hookMethod(scopedHook(*actionBarHooks.toTypedArray()))
    hookRedditFeatureFlag(ShowViewCountPatch::showViewCount)

    // Hide view counts in profile Posts and Comments tabs.
    val postStatsMapper = PostStatsCellDataMapperFingerprint.method
    val postStatsCall = ::postStatsCellDataMapperCall.method
    postStatsMapper.hookMethod(scopedHook(postStatsCall) {
        after {
            if (innerDepth == 0 && !it.hasThrowable()) {
                it.result = ShowViewCountPatch.hidePostStats(it.result)
            }
        }
    })
    val commentStatsClass = CommentStatsElementToStringFingerprint.declaredClass
    SubmittedCommentsFeedCommentStatsFingerprint.hookMethod {
        after {
            if (it.hasThrowable() || ShowViewCountPatch.hideCommentStats(1) != null) return@after
            val result = it.result ?: return@after
            when {
                commentStatsClass.isInstance(result) -> it.result = null
                result is List<*> && result.any { item -> commentStatsClass.isInstance(item) } -> {
                    it.result = result.filterNot { item -> commentStatsClass.isInstance(item) }
                }
            }
        }
    }

    hidePostHeaderElements()

    setExtensionIsPatchIncluded(ShowViewCountPatch::class.java)
    setExtensionIsPatchIncluded(FlipPostActionBarPatch::class.java)
}
