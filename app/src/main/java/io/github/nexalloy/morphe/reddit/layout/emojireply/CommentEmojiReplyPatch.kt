/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5575
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package io.github.nexalloy.morphe.reddit.layout.emojireply

import app.morphe.extension.reddit.patches.CommentEmojiReplyPatch
import app.morphe.extension.reddit.settings.Settings
import com.reddit.domain.model.Comment
import io.github.nexalloy.hookMethod
import io.github.nexalloy.morphe.reddit.misc.settings.SettingsHook
import io.github.nexalloy.morphe.setExtensionIsPatchIncluded
import io.github.nexalloy.patch
import io.github.nexalloy.singletonOf
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Proxy

/**
 * Adapter combining [kotlin.jvm.functions.Function0] and [CommentEmojiReplyPatch.CommentAction]
 * so [CommentEmojiReplyPatch.wrapLongPress] recognizes the long press action.
 */
private class AdaptedCommentAction(
    private val delegateInvoke: () -> Any?,
    private val commentIdProvider: () -> String,
    private val addReplyHandler: (Comment) -> Unit,
) : Function0<Any?>, CommentEmojiReplyPatch.CommentAction {
    override fun invoke(): Any? = delegateInvoke()
    override fun patch_getCommentId(): String = commentIdProvider()
    override fun patch_addReplyToThread(reply: Comment) = addReplyHandler(reply)
}

/**
 * Port of Morphe's `Comment emoji reply` patch (#5575).
 *
 * Note: Upstream targets Reddit 2026.40.0+ (`UserCommentElement$commentGestureHandling$1$3`).
 */
val RedditCommentEmojiReply = patch(
    name = "Comment emoji reply",
    description = "Adds an option to reply to a comment with an emoji by pressing and holding it.",
) {
    dependsOn(SettingsHook)
    // Hook isPatchIncluded() before touching CommentEmojiReplyPatch's static initializer,
    // which caches ENABLED = isPatchIncluded() && Settings.COMMENT_EMOJI_REPLY.get().
    setExtensionIsPatchIncluded(CommentEmojiReplyPatch::class.java)

    if (!Settings.COMMENT_EMOJI_REPLY.get()) return@patch

    val hostFunction0 = classLoader.loadClass("kotlin.jvm.functions.Function0")
    val hostFunction0Invoke = hostFunction0.getDeclaredMethod("invoke")

    val gestureCtor = CommentGestureConstructorFingerprint.constructor
    val commentActionClass = CommentActionLambdaFingerprint.declaredClass
    val commentIdField = ::commentActionCommentIdField.field.apply { isAccessible = true }
    val eventSinkField = ::commentActionEventSinkField.field.apply { isAccessible = true }
    val onEventMethod = ::commentActionOnEventMethod.method.apply { isAccessible = true }
    val receiveReplyEventCtor = ReceiveCommentReplyEventConstructorFingerprint.constructor.apply { isAccessible = true }

    val commentClass = classLoader.loadClass("com.reddit.domain.model.Comment")
    val getCommentIdMethod = classLoader
        .loadClass("com.reddit.domain.model.RedditIdentifierExtensionsKt")
        .getDeclaredMethod("getCommentId", commentClass)
        .apply { isAccessible = true }

    val repositoryCtor = RepositoryConstructorFingerprint.constructor
    val createMarkdown = CreateMarkdownFingerprint.method.apply { isAccessible = true }
    val continuationCtor = ::createMarkdownContinuationCtor.constructor.apply { isAccessible = true }
    val continuationInterface = continuationCtor.parameterTypes[1]
    val suspendedValue = ::createMarkdownSuspendedField.field.apply { isAccessible = true }.get(null)
    val labelField = ::createMarkdownLabelField.field.apply { isAccessible = true }
    val successValueField = ::createMarkdownSuccessValueField.field.apply { isAccessible = true }
    val successResultClass = successValueField.declaringClass

    val parentTypeComment = classLoader
        .loadClass("com.reddit.domain.model.comment.CreateCommentParentType")
        .getField("COMMENT")
        .get(null)
    val hostEmptyCoroutineContext = classLoader
        .loadClass("kotlin.coroutines.EmptyCoroutineContext")
        .singletonOf()
    val hostUnit = classLoader.loadClass("kotlin.Unit").singletonOf()

    fun adaptResult(raw: Any?): Any? {
        if (raw != null && successResultClass.isInstance(raw)) {
            return CommentEmojiReplyPatch.SuccessResult { successValueField.get(raw) }
        }
        return raw
    }

    fun newHostContinuation(completion: CommentEmojiReplyPatch.ReplyCompletion): Any =
        Proxy.newProxyInstance(classLoader, arrayOf(continuationInterface)) { proxy, method, args ->
            when {
                method.name == "equals" -> proxy === args?.firstOrNull()
                method.name == "hashCode" -> System.identityHashCode(proxy)
                method.name == "toString" -> "NexAlloyReplyCompletion"
                method.parameterCount == 0 -> hostEmptyCoroutineContext
                method.parameterCount == 1 && method.returnType == Void.TYPE -> {
                    completion.resumeWith(adaptResult(args?.firstOrNull()))
                    null
                }
                else -> null
            }
        }

    fun defaultArgValue(type: Class<*>): Any? = when (type) {
        java.lang.Boolean.TYPE -> false
        java.lang.Integer.TYPE -> 0
        java.lang.Long.TYPE -> 0L
        java.lang.Float.TYPE -> 0f
        java.lang.Double.TYPE -> 0.0
        java.lang.Short.TYPE -> 0.toShort()
        java.lang.Byte.TYPE -> 0.toByte()
        java.lang.Character.TYPE -> 0.toChar()
        else -> null
    }

    fun adaptRepository(rawRepo: Any): CommentEmojiReplyPatch.CommentRepository =
        CommentEmojiReplyPatch.CommentRepository { parentId, markdown, completion ->
            val hostCompletion = newHostContinuation(completion)
            val continuation = continuationCtor.newInstance(rawRepo, hostCompletion)
            // Mark as resumed so createMarkdown runs with this continuation as its own state.
            labelField.setInt(continuation, Int.MIN_VALUE)

            val paramTypes = createMarkdown.parameterTypes
            val args = Array<Any?>(paramTypes.size) { index ->
                when (index) {
                    0 -> parentTypeComment
                    1 -> parentId
                    2 -> markdown
                    paramTypes.lastIndex -> continuation
                    else -> defaultArgValue(paramTypes[index])
                }
            }
            val result = try {
                createMarkdown.invoke(rawRepo, *args)
            } catch (ex: InvocationTargetException) {
                throw ex.targetException
            }
            if (result === suspendedValue) null else adaptResult(result)
        }

    CommentEmojiReplyPatch.initialize(appContext)

    gestureCtor.hookMethod {
        before { param ->
            val rawLongPress = param.args[2] ?: return@before
            if (!commentActionClass.isInstance(rawLongPress)) return@before

            val adapted = AdaptedCommentAction(
                delegateInvoke = {
                    try {
                        hostFunction0Invoke.invoke(rawLongPress)
                    } catch (ex: InvocationTargetException) {
                        throw ex.targetException
                    }
                },
                commentIdProvider = { commentIdField.get(rawLongPress) as String },
                addReplyHandler = { reply ->
                    val replyId = getCommentIdMethod.invoke(null, reply) as? String
                    val event = receiveReplyEventCtor.newInstance(
                        reply, -1, null, null, replyId, false, false
                    )
                    val sink = eventSinkField.get(rawLongPress) ?: return@AdaptedCommentAction
                    onEventMethod.invoke(sink, event)
                },
            )

            @Suppress("UNCHECKED_CAST")
            val wrapped = CommentEmojiReplyPatch.wrapLongPress(adapted) as Function0<Any?>
            if (wrapped === adapted) return@before

            param.args[2] = Proxy.newProxyInstance(classLoader, arrayOf(hostFunction0)) { proxy, method, args ->
                when (method.name) {
                    "invoke" -> {
                        wrapped.invoke()
                        hostUnit
                    }
                    "equals" -> proxy === args?.firstOrNull()
                    "hashCode" -> System.identityHashCode(proxy)
                    "toString" -> "NexAlloyEmojiReplyLongPress"
                    else -> null
                }
            }
        }
    }

    repositoryCtor.hookMethod {
        after {
            if (!it.hasThrowable()) {
                it.thisObject?.let { repo ->
                    CommentEmojiReplyPatch.setCommentRepository(adaptRepository(repo))
                }
            }
        }
    }
}
