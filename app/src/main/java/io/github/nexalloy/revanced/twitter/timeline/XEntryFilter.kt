package io.github.nexalloy.revanced.twitter.timeline

import io.github.nexalloy.Patch
import io.github.nexalloy.hookMethod
import io.github.nexalloy.patch
import java.lang.reflect.Field

val XHideWhoToFollow: Patch = patch(
    name = "Hide who to follow",
    description = "Removes suggested account sections from timelines and profiles.",
) { dependsOn(XFilterEntries) }

val XHideRecommendedVideos: Patch = patch(
    name = "Hide recommended videos",
    description = "Removes Videos for you carousels while keeping regular video posts.",
) { dependsOn(XFilterEntries) }

internal class EntryRules(val ads: Boolean, val accounts: Boolean, val videos: Boolean) {
    fun hide(id: String): Boolean =
        (accounts && (id == "who-to-follow" || id.startsWith("who-to-follow-"))) ||
            (videos && id.startsWith("video-carousel-")) ||
            (ads && adToken.containsMatchIn(id))

    private companion object {
        // Match ID components, never post text or fragments of words like "thread".
        val adToken = Regex("(^|[-_:])(ad|promoted|superhero|rtb|jetfuel)([-_:]|$)", RegexOption.IGNORE_CASE)
    }
}

internal class PromotionFields(
    private val post: Field,
    private val user: Field,
    private val trend: Field,
    private val trendPromotion: Field,
) {
    fun matches(entry: Any): Boolean = when {
        post.declaringClass.isInstance(entry) -> post.get(entry) != null
        user.declaringClass.isInstance(entry) -> user.get(entry) != null
        trend.declaringClass.isInstance(entry) -> trend.get(entry)?.let { trendPromotion.get(it) } != null
        else -> false
    }
}

// One dependency for all three toggles. The existing batch hooks also handle cached timelines.
internal val XFilterEntries: Patch = patch {
    val rules = EntryRules(isPatchEnabled(XHideTimelineAds), isPatchEnabled(XHideWhoToFollow),
        isPatchEnabled(XHideRecommendedVideos))
    val id = ::xEntryId.method
    val promotions = if (rules.ads) {
        val metadata = XPromotedMetadataToStringFingerprint.declaredClass
        val post = XRawPostToStringFingerprint.declaredClass.declaredFields.single { it.type == metadata }
        PromotionFields(post.apply { isAccessible = true }, ::xUserPromotion.field,
            ::xTrendModel.field, ::xTrendPromotion.field)
    } else null
    for (converter in listOf(XConvertEntry.method, XConvertItem.method)) {
        converter.hookMethod {
            after { param ->
                val entry = param.result ?: return@after
                val drop = runCatching {
                    promotions?.matches(entry) == true || rules.hide(id.invoke(entry) as? String ?: "")
                }.getOrDefault(false)
                if (drop) param.result = null
            }
        }
    }
}
