package io.github.nexalloy.revanced.facebook.ad

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PeopleYouMayKnowFilterTest {
    class UnitModel(private val mTypeTag: Int)
    class Edge(private val model: Any?) {
        fun getCachedVirtualModel(field: Int): Any? = if (field == "node".hashCode()) model else null
    }

    private val filter = PeopleYouMayKnowFilter(Edge::class.java, UnitModel::class.java)
    private val suggestions = Edge(UnitModel(-349827108))

    @Test fun hidesOnlyHomeSuggestions() {
        for (feed in listOf("top_stories", "offline", "feed_pymk_csr")) {
            assertTrue(filter.hides(feed, suggestions))
        }
        for (feed in listOf("friends", "groups_tab", "stories_tray", null)) {
            assertFalse(filter.hides(feed, suggestions))
        }
    }

    @Test fun keepsOtherCardsAndMissingModels() {
        for (name in listOf("Story", "PagesYouMayLikeFeedUnit", "FriendRequest", "PeopleYouMayKnowFeedUnitItem")) {
            assertFalse(filter.hides("top_stories", Edge(UnitModel(typeTag(name)))))
        }
        for (item in listOf(null, Edge(null), Edge("People You May Know"), Any())) {
            assertFalse(filter.hides("top_stories", item))
        }
    }
}
