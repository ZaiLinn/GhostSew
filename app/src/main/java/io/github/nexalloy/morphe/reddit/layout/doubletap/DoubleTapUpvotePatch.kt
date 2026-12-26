/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5570
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package io.github.nexalloy.morphe.reddit.layout.doubletap

import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import app.morphe.extension.reddit.patches.DoubleTapUpvotePatch
import app.morphe.extension.reddit.settings.Settings
import io.github.nexalloy.hookMethod
import io.github.nexalloy.morphe.reddit.layout.copytext.ComposeDispatchTouchEventFingerprint
import io.github.nexalloy.morphe.reddit.misc.settings.SettingsHook
import io.github.nexalloy.morphe.setExtensionIsPatchIncluded
import io.github.nexalloy.patch
import java.lang.ref.WeakReference
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Proxy

/**
 * Wrapper carrying the original host click event alongside its adapted [DoubleTapUpvotePatch.ClickEvent].
 */
private open class AdaptedClickEvent(
    val rawEvent: Any,
    private val linkId: String,
    private val location: Any?,
    private val transitionParams: DoubleTapUpvotePatch.TransitionParams?,
) : DoubleTapUpvotePatch.ClickEvent {
    override fun patch_getLinkId(): String = linkId
    override fun patch_getTransitionParams(): Any? = transitionParams
    override fun patch_getClickLocation(): Any? = location
}

/**
 * Simple name matches [DoubleTapUpvotePatch]'s GALLERY_CLICK_EVENT_NAME ("OnClickGalleryImage")
 * so gallery posts receive the extended double-tap timeout.
 */
private class OnClickGalleryImage(
    rawEvent: Any,
    linkId: String,
    transitionParams: DoubleTapUpvotePatch.TransitionParams?,
) : AdaptedClickEvent(rawEvent, linkId, null, transitionParams)

/**
 * Port of Morphe's `Double-tap to upvote` patch (#5570).
 */
val RedditDoubleTapUpvote = patch(
    name = "Double-tap to upvote",
    description = "Adds an option to upvote a post in the feed by double-tapping it.",
) {
    dependsOn(SettingsHook)
    setExtensionIsPatchIncluded(DoubleTapUpvotePatch::class.java)

    // The setting requires an app restart, so avoid hooking Compose touch dispatch when disabled.
    if (!Settings.DOUBLE_TAP_UPVOTE.get()) return@patch

    val linkIdField = ::scoreBarLinkIdField.field.apply { isAccessible = true }
    val voteField = ::scoreBarVoteField.field.apply { isAccessible = true }
    val promotedField = ::scoreBarPromotedField.field.apply { isAccessible = true }
    val uniqueIdField = ::scoreBarUniqueIdField.field.apply { isAccessible = true }
    val identifierField = ::scoreBarIdentifierField.field.apply { isAccessible = true }
    val voteClickedCtor = ::onVoteClickedConstructor.constructor.apply { isAccessible = true }

    val voteDirectionClass = classLoader.loadClass("com.reddit.domain.model.vote.VoteDirection")
    val voteDirectionUp = voteDirectionClass.getField("UP").get(null)
    val voteDirectionNone = voteDirectionClass.getField("NONE").get(null)
    val voteButtonDirectionUp = classLoader
        .loadClass("com.reddit.ui.compose.ds.VoteButtonDirection")
        .getField("Up")
        .get(null)

    val onEventField = ::feedContextOnEventField.field.apply { isAccessible = true }
    val hostFunction1 = classLoader.loadClass("kotlin.jvm.functions.Function1")
    val hostFunction1Invoke = hostFunction1.getDeclaredMethod("invoke", Any::class.java)

    val postBoundsField = ::transitionPostBoundsField.field.apply { isAccessible = true }
    val postMediaBoundsField = ::transitionPostMediaBoundsField.field.apply { isAccessible = true }

    val onClickLinkClass = OnClickLinkConstructorFingerprint.declaredClass
    val onClickLinkId = ::onClickLinkIdField.field.apply { isAccessible = true }
    val onClickLinkLocation = ::onClickLinkLocationField.field.apply { isAccessible = true }
    val onClickLinkTransition = ::onClickLinkTransitionField.field.apply { isAccessible = true }

    val onClickImageClass = OnClickImageConstructorFingerprint.declaredClass
    val onClickImageId = ::onClickImageLinkIdField.field.apply { isAccessible = true }
    val onClickImageTransition = ::onClickImageTransitionField.field.apply { isAccessible = true }

    val onClickGalleryClass = OnClickGalleryImageConstructorFingerprint.declaredClass
    val onClickGalleryId = ::onClickGalleryLinkIdField.field.apply { isAccessible = true }
    val onClickGalleryTransition = ::onClickGalleryTransitionField.field.apply { isAccessible = true }

    fun adaptTransitionParams(raw: Any?): DoubleTapUpvotePatch.TransitionParams? {
        if (raw == null) return null
        return object : DoubleTapUpvotePatch.TransitionParams {
            override fun patch_getPostBounds(): RectF? = postBoundsField.get(raw) as? RectF
            override fun patch_getPostMediaBounds(): RectF? = postMediaBoundsField.get(raw) as? RectF
        }
    }

    fun adaptEvent(raw: Any?): Any? {
        if (raw == null) return null
        return when {
            onClickLinkClass.isInstance(raw) -> {
                val id = onClickLinkId.get(raw) as? String ?: return raw
                AdaptedClickEvent(
                    rawEvent = raw,
                    linkId = id,
                    location = onClickLinkLocation.get(raw),
                    transitionParams = adaptTransitionParams(onClickLinkTransition.get(raw)),
                )
            }
            onClickGalleryClass.isInstance(raw) -> {
                val id = onClickGalleryId.get(raw) as? String ?: return raw
                OnClickGalleryImage(
                    rawEvent = raw,
                    linkId = id,
                    transitionParams = adaptTransitionParams(onClickGalleryTransition.get(raw)),
                )
            }
            onClickImageClass.isInstance(raw) -> {
                val id = onClickImageId.get(raw) as? String ?: return raw
                AdaptedClickEvent(
                    rawEvent = raw,
                    linkId = id,
                    location = null,
                    transitionParams = adaptTransitionParams(onClickImageTransition.get(raw)),
                )
            }
            else -> raw
        }
    }

    fun unwrapEvent(event: Any?): Any? =
        if (event is AdaptedClickEvent) event.rawEvent else event

    fun adaptScoreBar(raw: Any): DoubleTapUpvotePatch.ScoreBar {
        val rawRef = WeakReference(raw)
        val cachedLinkId = linkIdField.get(raw) as? String
        return object : DoubleTapUpvotePatch.ScoreBar {
            override fun patch_getLinkId(): String? =
                rawRef.get()?.let { linkIdField.get(it) as? String } ?: cachedLinkId

            override fun patch_isUpvoted(): Boolean {
                val target = rawRef.get() ?: return true
                return voteField.get(target) === voteDirectionUp
            }

            override fun patch_newUpvoteEvent(): Any? {
                val target = rawRef.get() ?: return null
                val currentVote = voteField.get(target) ?: voteDirectionNone
                return voteClickedCtor.newInstance(
                    linkIdField.get(target),
                    identifierField.get(target),
                    uniqueIdField.get(target),
                    promotedField.getBoolean(target),
                    voteButtonDirectionUp,
                    currentVote,
                )
            }
        }
    }

    // Track score bars of feed posts.
    ScoreBarConstructorFingerprint.hookMethod {
        after {
            if (!it.hasThrowable()) {
                it.thisObject?.let { bar ->
                    DoubleTapUpvotePatch.onScoreBarCreated(adaptScoreBar(bar))
                }
            }
        }
    }

    // Wrap the feed context's onEvent Function1 with a host-classloader proxy backed by
    // DoubleTapUpvotePatch.wrapOnEvent.
    FeedContextConstructorFingerprint.hookMethod {
        after {
            if (it.hasThrowable()) return@after
            val context = it.thisObject ?: return@after
            val originalHostOnEvent = onEventField.get(context) ?: return@after
            val moduleForwarder: (Any?) -> Any? = { event ->
                val unwrapped = unwrapEvent(event)
                if (unwrapped == null) {
                    null
                } else {
                    try {
                        hostFunction1Invoke.invoke(originalHostOnEvent, unwrapped)
                    } catch (ex: InvocationTargetException) {
                        throw ex.targetException
                    }
                }
            }
            @Suppress("UNCHECKED_CAST")
            val wrappedModuleOnEvent =
                DoubleTapUpvotePatch.wrapOnEvent(moduleForwarder) as (Any?) -> Any?
            if (wrappedModuleOnEvent === moduleForwarder) return@after

            val hostProxy = Proxy.newProxyInstance(classLoader, arrayOf(hostFunction1)) { proxy, method, args ->
                when (method.name) {
                    "invoke" -> wrappedModuleOnEvent.invoke(adaptEvent(args?.firstOrNull()))
                    "equals" -> proxy === args?.firstOrNull()
                    "hashCode" -> System.identityHashCode(proxy)
                    "toString" -> "NexAlloyDoubleTapOnEvent"
                    else -> null
                }
            }
            onEventField.set(context, hostProxy)
        }
    }

    // Track second taps on images/galleries via Compose touch dispatch.
    ComposeDispatchTouchEventFingerprint.hookMethod {
        before {
            val view = it.thisObject as? View ?: return@before
            val event = it.args.firstOrNull() as? MotionEvent ?: return@before
            DoubleTapUpvotePatch.onComposeTouchEvent(view, event)
        }
    }
}
