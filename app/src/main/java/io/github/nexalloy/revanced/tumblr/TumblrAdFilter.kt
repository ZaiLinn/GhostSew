package io.github.nexalloy.revanced.tumblr

import io.github.nexalloy.common.changedFeedOrNull
import java.lang.reflect.Method

// Exact enum values verified in 47.3.0.110. Ordinary banners/posts of unknown types stay.
internal val tumblrAdTypes = setOf(
    "BANNER", "RICH_BANNER", "BLAZED_POST", "GEMINI_AD", "FACEBOOK_BIDDAABLE",
    "NIMBUS_AD", "DISPLAY_IO_INTERSCROLLER_S2S_ADS", "VUNGLE_AD", "CLIENT_SIDE_AD",
    "CLIENT_SIDE_MEDIATION", "DISPLAY_IO_INTERSCROLLER_AD", "GOOGLE_NATIVE",
)

internal fun filterTumblrAds(items: List<*>, isAd: (Any) -> Boolean): List<*> {
    return items.changedFeedOrNull { item ->
        if (runCatching { isAd(item) }.getOrDefault(false)) null else item
    } ?: items
}

internal class TumblrAdFilter(
    private val wrapper: Class<*>, private val data: Method,
    private val type: Method, private val sponsored: Method,
) {
    fun isAd(item: Any): Boolean {
        if (!wrapper.isInstance(item)) return false
        if (runCatching { sponsored.invoke(item) == true }.getOrDefault(false)) return true
        val content = runCatching { data.invoke(item) }.getOrNull() ?: return false
        val name = runCatching { (type.invoke(content) as? Enum<*>)?.name }.getOrNull()
        return name in tumblrAdTypes
    }
}
