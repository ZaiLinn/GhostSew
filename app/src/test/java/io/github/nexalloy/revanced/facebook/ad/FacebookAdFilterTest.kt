package io.github.nexalloy.revanced.facebook.ad

import org.junit.jupiter.api.Test
import kotlin.test.*

enum class TestCategory { ORGANIC, SPONSORED, FB_SHORTS }
open class TestEdge(private val category: TestCategory, val text: String = "") {
    open fun category(): TestCategory = category
}

class FacebookAdFilterTest {
    private val filter = FacebookAdFilter(TestEdge::class.java, TestCategory::class.java) { it.toList() }

    class CachedEdge(val node: Any?) {
        fun getCachedVirtualModel(hash: Int): Any? {
            check(hash == 3386882)
            return node
        }
    }

    @Test fun readsOnlyTheCachedNodeAndKeepsUnknownModels() {
        val reader = FeedNodeReader(CachedEdge::class.java)
        val node = Any()
        assertSame(node, reader.read(CachedEdge(node)))
        assertNull(reader.read(CachedEdge(null)))
        assertNull(reader.read(Any()))
    }

    @Test fun `removes sponsored edge but preserves organic sponsored words`() {
        val organic = TestEdge(TestCategory.ORGANIC, "SPONSORED: discussing sponsored posts")
        val ad = TestEdge(TestCategory.SPONSORED)
        val original = listOf(organic, ad, null)
        assertEquals(listOf(organic, null), filter.filtered(original))
        assertEquals(3, original.size)
    }

    @Test fun `unchanged list preserves identity`() {
        val list = listOf(TestEdge(TestCategory.ORGANIC), Any(), null)
        assertSame(list, filter.filtered(list))
    }

    @Test fun `all ads yield empty list rather than null`() {
        assertEquals(emptyList<Any?>(), filter.filtered(listOf(TestEdge(TestCategory.SPONSORED))))
    }

    @Test fun `failed category reads keep the item`() {
        val broken = object : TestEdge(TestCategory.SPONSORED) {
            override fun category(): TestCategory = error("host failed")
        }
        val list = listOf(broken)
        assertSame(list, filter.filtered(list))
    }

    @Test fun `shorts container is preserved`() {
        assertFalse(filter.sponsored(TestEdge(TestCategory.FB_SHORTS)))
    }
}
