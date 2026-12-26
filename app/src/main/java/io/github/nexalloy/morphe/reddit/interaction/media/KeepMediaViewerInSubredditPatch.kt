/*
 * Adapted from Morphe's Keep media viewer in subreddit patch.
 * https://github.com/MorpheApp/morphe-patches/pull/5155
 */

package io.github.nexalloy.morphe.reddit.interaction.media

import app.morphe.extension.reddit.patches.KeepMediaViewerInSubredditPatch
import app.morphe.extension.reddit.settings.Settings
import io.github.nexalloy.hookMethod
import io.github.nexalloy.morphe.setExtensionIsPatchIncluded
import io.github.nexalloy.patch
import io.github.nexalloy.scopedHook
import java.lang.reflect.Constructor
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.util.Collections
import java.util.WeakHashMap

private data class RecommendedRequestTarget(
    val method: Method,
    val continuationConstructor: Constructor<*>,
    val contextField: Field,
    val contextIndex: Int,
)

internal val KeepMediaViewerInSubreddit = patch(
    name = "Keep media viewer in subreddit",
    description = "Limits media viewer swipes to posts from the original subreddit.",
) {
    val mediaContext = classLoader.loadClass("com.reddit.domain.model.media.MediaContext")
    val getListingType = mediaContext.getMethod("getListingType")
    val getSeedSubredditIds = mediaContext.getMethod("getSeedSubredditIds")
    val listingType = getListingType.returnType
    val subreddit = listingType.getField("SUBREDDIT").get(null)
    val userSubmitted = listingType.getField("USER_SUBMITTED").get(null)
    val submittedPosts = listingType.getField("SUBMITTED_POSTS").get(null)
    val link = classLoader.loadClass("com.reddit.domain.model.Link")
    val getSubredditId = link.getMethod("getSubredditId")
    val listingConstructor = ::mediaRequestListingConstructor.constructor

    val requests = listOf(
        RecommendedMediaRequestFingerprint.method to "getRecommendedMedia",
        RecommendedVideosRequestFingerprint.method to "getRecommendedVideos",
    ).map { (method, name) ->
        val continuation = classLoader.loadClass("com.reddit.data.remote.RemoteGqlLinkDataSource\$$name\$1")
        val continuationConstructor = continuation.declaredConstructors.single { !it.isSynthetic }
        val contextField = continuation.getDeclaredField("L\$1").apply { isAccessible = true }
        val contextIndex = method.parameterTypes.indexOf(mediaContext)
        check(contextIndex >= 0)
        RecommendedRequestTarget(method, continuationConstructor, contextField, contextIndex)
    }
    val continuationContexts = Collections.synchronizedMap(WeakHashMap<Any, Any>())

    fun subredditOf(context: Any?, type: Any?): String? {
        if (context == null || type == null || type === userSubmitted || type === submittedPosts) return null
        val ids = getSeedSubredditIds.invoke(context) as? List<*> ?: return null
        return ids.singleOrNull() as? String
    }

    for (target in requests) {
        target.method.hookMethod(scopedHook(
            target.continuationConstructor to {
                after {
                    if (innerDepth != 0 || it.hasThrowable() || !Settings.KEEP_MEDIA_VIEWER_IN_SUBREDDIT.get()) {
                        return@after
                    }
                    // Reddit 2026.39.1 clears L$1 to null before suspending, so remember the
                    // MediaContext against the exact ContinuationImpl constructed for this call.
                    val context = outerParam.args[target.contextIndex] ?: return@after
                    val created = it.thisObject ?: return@after
                    continuationContexts[created] = context
                }
            },
            getListingType to {
                after {
                    if (innerDepth == 0 && !it.hasThrowable() && Settings.KEEP_MEDIA_VIEWER_IN_SUBREDDIT.get() &&
                        subredditOf(it.thisObject, it.result) != null
                    ) {
                        it.result = subreddit
                    }
                }
            },
            listingConstructor to {
                before {
                    if (innerDepth != 0) return@before
                    val continuation = outerParam.args.lastOrNull()
                    val capturedContext = continuation?.let(continuationContexts::remove)
                    if (!Settings.KEEP_MEDIA_VIEWER_IN_SUBREDDIT.get()) return@before
                    val context = outerParam.args[target.contextIndex]
                        ?: capturedContext
                        ?: continuation
                            ?.takeIf(target.contextField.declaringClass::isInstance)
                            ?.let(target.contextField::get)
                        ?: return@before
                    // On resumption the input arguments are null, and newer builds also clear L$1.
                    // Use the context captured for this continuation, falling back to L$1.
                    val id = subredditOf(context, getListingType.invoke(context)) ?: return@before
                    val posts = it.args[0] as? List<*> ?: return@before
                    var foundMatchingPost = false
                    val filtered = posts.filter { post ->
                        if (!link.isInstance(post)) return@filter true
                        val matches = id == getSubredditId.invoke(post)
                        if (matches) foundMatchingPost = true
                        matches
                    }
                    if (filtered.size != posts.size) it.args[0] = filtered
                    if (posts.isNotEmpty() && !foundMatchingPost) it.args[1] = null
                }
            },
        ))
    }
    setExtensionIsPatchIncluded(KeepMediaViewerInSubredditPatch::class.java)
}
