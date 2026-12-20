package io.github.nexalloy.revanced.twitter.timeline

import org.junit.jupiter.api.Test
import kotlin.test.*

class XEntryFilterTest {
    private class Post(@JvmField val metadata: Any?)
    private class User(@JvmField val metadata: Any?)
    private class Trend(@JvmField val metadata: Any?)
    private class TrendItem(@JvmField val trend: Trend?)

    @Test fun `only entries with promotion metadata match`() {
        val fields = PromotionFields(Post::class.java.getField("metadata"), User::class.java.getField("metadata"),
            TrendItem::class.java.getField("trend"), Trend::class.java.getField("metadata"))
        for (entry in listOf(Post(1), User(1), TrendItem(Trend(1)))) assertTrue(fields.matches(entry))
        for (entry in listOf(Post(null), User(null), TrendItem(null), TrendItem(Trend(null)), Any())) {
            assertFalse(fields.matches(entry))
        }
    }

    @Test fun `three switches act independently and ad IDs require whole tokens`() {
        val ads = listOf("promoted-tweet-42", "ad-1", "home-ad-7", "superhero-9", "trend-promoted_8",
            "RTB:1", "jetfuel-77", "search-superhero-0")
        val users = listOf("who-to-follow", "who-to-follow-1")
        val videos = listOf("video-carousel-1")
        val normal = listOf("", "thread-1", "tweet-42", "unpromoted", "birthday", "superheroes",
            "video-1", "post-who-to-follow", "profile-adam", "who-to-following")
        for (mask in 0..7) {
            val rules = EntryRules(mask and 1 != 0, mask and 2 != 0, mask and 4 != 0)
            for (id in ads) assertEquals(rules.ads, rules.hide(id), id)
            for (id in users) assertEquals(rules.accounts, rules.hide(id), id)
            for (id in videos) assertEquals(rules.videos, rules.hide(id), id)
            for (id in normal) assertFalse(rules.hide(id), id)
        }
    }
}
