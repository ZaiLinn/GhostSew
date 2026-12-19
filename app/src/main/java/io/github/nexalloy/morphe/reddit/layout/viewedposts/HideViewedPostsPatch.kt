/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6493
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package io.github.nexalloy.morphe.reddit.layout.viewedposts

import app.morphe.extension.reddit.patches.HideViewedPostsPatch
import app.morphe.extension.reddit.settings.Settings
import io.github.nexalloy.SwitchableHookGroup
import io.github.nexalloy.addHook
import io.github.nexalloy.patch
import io.github.nexalloy.watchHookSettings
import io.github.nexalloy.morphe.reddit.layout.feed.FeedElementProcessorFingerprint
import io.github.nexalloy.morphe.reddit.layout.feed.FeedFilterLinkConstructorFingerprint
import io.github.nexalloy.morphe.reddit.layout.feed.feedElementLinkIdMethod
import io.github.nexalloy.morphe.setExtensionIsPatchIncluded
import java.lang.reflect.Method

/**
 * The APK's feed elements do not implement the extension interfaces in the runtime module,
 * so the filter gets adapters and the host elements are restored afterwards.
 */
private class ViewedFeedElementAdapter(
    val element: Any,
    private val linkId: String?,
) : HideViewedPostsPatch.FeedElement {
    override fun getLinkId(): String? = linkId
}

private fun Method.adaptViewedFeedElement(element: Any?): ViewedFeedElementAdapter? {
    if (element == null || !declaringClass.isInstance(element)) return null
    return ViewedFeedElementAdapter(element, invoke(element) as? String)
}

/** Reads the post data of the host post model without linking to the host class loader. */
private class ViewedLinkAccess(type: Class<*>) {
    private val id = type.getMethod("getId")
    private val title = type.getMethod("getTitle")
    private val community = type.getMethod("getSubredditNamePrefixed")
    private val promoted = type.getMethod("getPromoted")

    fun report(link: Any) {
        HideViewedPostsPatch.onLinkCreated(
            id.invoke(link) as? String,
            title.invoke(link) as? String,
            community.invoke(link) as? String,
            promoted.invoke(link) as? Boolean ?: false,
        )
    }
}

/** Port of Morphe #6493. */
internal val hideViewedPosts = patch(
    name = "Hide viewed posts",
    description = "Hides posts you have already viewed from the Home, Following and Popular feeds.",
) {
    val processor = FeedElementProcessorFingerprint.method
    val linkConstructor = FeedFilterLinkConstructorFingerprint.constructor
    val linkId = ::feedElementLinkIdMethod.method
    val linkAccess = ViewedLinkAccess(linkConstructor.declaringClass)
    val markLinkAsRead = MarkLinkAsReadFingerprint.method
    val markLinksAsSeen = MarkLinksAsSeenFingerprint.method
    val switchSession = SwitchSessionFingerprint.memberOrNull

    val hooks = SwitchableHookGroup {
        addHook(markLinkAsRead) {
            before { param ->
                // Null when Reddit resumes the hooked coroutine.
                HideViewedPostsPatch.onPostOpened(param.args.getOrNull(0) as? String)
            }
        }
        addHook(markLinksAsSeen) {
            before { param ->
                val linkIds = param.args.getOrNull(0) as? List<*> ?: return@before
                HideViewedPostsPatch.onPostsSeen(linkIds.filterIsInstance<String>())
            }
        }
        addHook(linkConstructor) {
            after { param ->
                if (param.hasThrowable()) return@after
                linkAccess.report(param.thisObject)
            }
        }
        addHook(processor) {
            before { param ->
                val elements = param.args.getOrNull(1) as? List<*> ?: return@before
                val feedType = param.args.getOrNull(0)
                val adapters = elements.map { linkId.adaptViewedFeedElement(it) ?: it }
                val filtered = HideViewedPostsPatch.filterFeedElements(feedType, adapters)
                if (filtered !== adapters) {
                    param.args[1] = filtered.map { if (it is ViewedFeedElementAdapter) it.element else it }
                }
            }
        }
    }

    // Stays installed while the patch is on, so the incognito state is known
    // as soon as the setting is turned on.
    val sessionHooks = SwitchableHookGroup {
        switchSession?.let { member ->
            addHook(member) {
                before { param ->
                    val session = param.args.getOrNull(0) ?: return@before
                    val incognito = runCatching {
                        session.javaClass.getMethod("isIncognito").invoke(session) as? Boolean
                    }.getOrNull() ?: false
                    HideViewedPostsPatch.onSessionChanged(incognito)
                }
            }
        }
    }

    setExtensionIsPatchIncluded(HideViewedPostsPatch::class.java)
    watchHookSettings("Reddit hide viewed posts", Settings.HIDE_VIEWED_POSTS) {
        hooks.setEnabled(Settings.HIDE_VIEWED_POSTS.get() != HideViewedPostsPatch.ViewedPosts.OFF)
        sessionHooks.setEnabled(true)
    }
}
