package io.github.nexalloy.revanced.facebook.ad

import io.github.nexalloy.hookMethod
import io.github.nexalloy.patch
import io.github.nexalloy.revanced.facebook.reels.feedTailAdders
import java.lang.reflect.Modifier

internal const val FEED_TYPE = "com.facebook.api.feedtype.FeedType"
internal const val PYMK_UNIT = "PaginatedPeopleYouMayKnowFeedUnit"

// FeedStoryCategory has no dedicated PYMK category on 588 or 591. Match the
// whole suggestion unit, never its users or text rendered inside ordinary posts.
internal class PeopleYouMayKnowFilter(edge: Class<*>, tree: Class<*>) {
    private val nodes = FeedNodeReader(edge)
    private val tag = tree.getDeclaredField("mTypeTag").apply { isAccessible = true }
    private val suggestionTag = typeTag(PYMK_UNIT)

    fun hides(feed: String?, edge: Any?): Boolean {
        if (feed != "top_stories" && feed != "offline" && feed != "feed_pymk_csr") return false
        val unit = edge?.let(nodes::read) ?: return false
        return tag.declaringClass.isInstance(unit) && tag.getInt(unit) == suggestionTag
    }
}

internal val HidePeopleYouMayKnow = patch(
    name = "Hide People You May Know",
    description = "Hide friend suggestion cards in the home feed. Keep the Friends tab and friend requests.",
) {
    val edge = classLoader.loadClass(EDGE)
    val filter = PeopleYouMayKnowFilter(edge, classLoader.loadClass(TREE_JNI))
    val feedType = classLoader.loadClass(FEED_TYPE)
    // Reuse the existing cached finders for direct insertions and page appends.
    val targets = ::feedEdgeFunnels.dexMethodList + ::feedTailAdders.dexMethodList
    var installed = 0
    for (method in targets.map { it.toMethod() }.distinct()) {
        if (method.returnType != Boolean::class.javaPrimitiveType || Modifier.isStatic(method.modifiers)) continue
        val index = method.parameterTypes.indexOf(edge)
        if (index < 0) continue
        val feed = method.declaringClass.declaredFields.singleOrNull {
            !Modifier.isStatic(it.modifiers) && it.type == feedType
        }?.apply { isAccessible = true } ?: continue
        method.hookMethod {
            before { param ->
                val hide = runCatching {
                    filter.hides(feed.get(param.thisObject)?.toString(), param.args[index])
                }.getOrDefault(false)
                if (hide) param.result = false
            }
        }
        installed++
    }
    check(installed > 0) { "No Facebook home feed insertion hooks matched" }
}
