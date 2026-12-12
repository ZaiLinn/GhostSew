package io.github.nexalloy.revanced.meta.filter

import org.junit.jupiter.api.Test
import kotlin.test.*

class ModelFilterTest {
    class Caption(val text: String) {
        fun Csa(): String = text
    }
    class Id(@JvmField val AAb: String)
    class Media(val text: String, id: String) {
        @JvmField val A04 = Id(id)
        var reads = 0
        fun A33(): Caption {
            reads++
            return Caption(text)
        }
    }
    class Packed(@JvmField val A00: Media)
    class Item(@JvmField val A04: Packed)
    class ThreadModel(
        val A00: Int, val A01: Int, val A02: Int, val A03: Int, val A04: Int,
        val A07: Int, val A06: Int, val A05: Int, val A08: List<Item>,
    )
    class Row(val A00: ThreadModel)
    class Container(val A00: ThreadModel, val A01: Int, val A02: String)
    class Page(
        val A00: Int, val A01: Int, val A03: Int, val A02: Int, val A04: Int,
        val A05: Int, val A06: List<*>, val A07: Int, val A08: Int,
    )

    class ImmutableRows(private val rows: List<*>) : List<Any?> by rows {
        var appended = 0
        fun append(suffix: Collection<*>): ImmutableRows {
            appended += suffix.size
            return ImmutableRows(rows + suffix)
        }
        fun failedAppend(suffix: Collection<*>): ImmutableRows = error("unsupported size: ${suffix.size}")
    }

    companion object {
        @JvmStatic fun immutable(items: Iterable<*>) = ImmutableRows(items.toList())
    }

    private val script = ScriptFilter("这\t這\n".byteInputStream())
    private fun filter(append: String? = null) = ModelFilter(script, true, false, true, false,
        ModelFilterTest::class.java.getMethod("immutable", Iterable::class.java),
        Page::class.java, ThreadModel::class.java, Container::class.java,
        Row::class.java, Packed::class.java,
        append?.let { ImmutableRows::class.java.getMethod(it, Collection::class.java) })
    private fun item(text: String, id: String) = Item(Packed(Media(text, id)))
    private fun model(vararg items: Item) = ThreadModel(0, 1, 2, 3, 4, 7, 6, 5, items.toList())
    private fun page(vararg rows: Any?) = Page(0, 1, 3, 2, 4, 5, rows.toList(), 7, 8)

    @Test fun repeatedHomeEmissionPreservesCleanRowsAndReusesFilteredRows() {
        val filter = filter()
        val original = item("hello", "a")
        val hidden = item("这是", "b")
        val clean = Row(model(original))
        val untouched = page(clean, null)
        assertSame(untouched, filter.homeState(untouched))
        val mixed = Row(model(original, hidden))
        val dirty = page(clean, null, Row(model(hidden)), mixed, "tail")
        val first = filter.homeState(dirty) as Page
        val second = filter.homeState(dirty) as Page
        assertEquals(4, first.A06.size)
        assertSame(clean, first.A06[0])
        assertNull(first.A06[1])
        assertSame(first.A06[2], second.A06[2])
        assertEquals(listOf(original), (first.A06[2] as Row).A00.A08)
        assertEquals("tail", first.A06.last())
        assertEquals(1, hidden.A04.A00.reads)
        assertEquals(5, dirty.A06.size)
        assertEquals(2, mixed.A00.A08.size)
    }

    @Test fun sameImmutableRowsKeepTheirIdentityAcrossLoadingChanges() {
        val filter = filter()
        val rows = ImmutableRows(listOf(Row(model(item("这", "1"))), "tail"))
        val first = filter.homeState(Page(0, 1, 3, 2, 4, 5, rows, 7, 8)) as Page
        val otherRows = ImmutableRows(listOf("other", Row(model(item("这", "2")))))
        val other = filter.homeState(Page(0, 1, 3, 2, 4, 5, otherRows, 7, 4)) as Page
        val loading = filter.homeState(Page(0, 1, 3, 2, 4, 5, rows, 7, 9)) as Page
        assertSame(first.A06, loading.A06)
        val following = filter.homeState(Page(0, 1, 3, 2, 4, 5, otherRows, 7, 5)) as Page
        assertSame(other.A06, following.A06)
        assertEquals("other", following.A06.single())
        assertEquals(5, following.A08)
        assertEquals(9, loading.A08)
        assertEquals(listOf("tail"), loading.A06.toList())
        val mutable = rows.toMutableList()
        val state = Page(0, 1, 3, 2, 4, 5, mutable, 7, 8)
        filter.homeState(state)
        mutable[1] = "edited"
        assertEquals("edited", (filter.homeState(state) as Page).A06.single())
    }

    private fun ModelFilter.emit(rows: List<*>): List<*> =
        (homeState(Page(0, 1, 3, 2, 4, 5, rows, 7, 8)) as Page).A06

    @Test fun paginationAppendsOnlyVisibleRowsAndFallsBackWhenUnavailable() {
        for (method in listOf("append", "failedAppend", null)) {
            val filter = filter(method)
            val first = Row(model(item("hello", "1")))
            val hidden = Row(model(item("这", "2")))
            val tail = Row(model(item("world", "3")))
            val base = ImmutableRows(listOf(first, null, hidden))
            val kept = filter.emit(base) as ImmutableRows
            val more = ImmutableRows(base + listOf(hidden, tail, null))
            assertEquals(listOf(first, null, tail, null), filter.emit(more).toList())
            assertEquals(if (method == "append") 2 else 0, kept.appended)
            assertEquals(listOf(first, null), kept.toList())
            assertEquals(3, base.size)
        }
    }

    @Test fun appendToCleanFeedPreservesIdentityUntilFirstRemoval() {
        val filter = filter("append")
        val base = ImmutableRows(listOf("head", null))
        val hidden = Row(model(item("这", "2")))
        val clean = ImmutableRows(base + "organic")
        assertSame(base, filter.emit(base))
        assertSame(clean, filter.emit(clean))
        val dirty = ImmutableRows(clean + listOf(null, "middle", hidden, "tail"))
        val result = filter.emit(dirty)
        assertEquals(listOf("head", null, "organic", null, "middle", "tail"), result.toList())
        assertEquals(3, clean.appended)
        assertSame(result, filter.emit(ImmutableRows(dirty + hidden)))
    }

    @Test fun replacedReorderedAndShortenedFeedsAreRechecked() {
        val filter = filter("append")
        val hidden = Row(model(item("这", "a")))
        val replacement = Row(model(item("changed", "a")))
        val base = ImmutableRows(listOf("head", hidden, "tail"))
        assertEquals(listOf("head", "tail"), filter.emit(base).toList())
        val edited = ImmutableRows(listOf("head", replacement, "tail", "extra"))
        assertSame(edited, filter.emit(edited))
        val reordered = ImmutableRows(listOf("tail", replacement, "head", "extra"))
        assertSame(reordered, filter.emit(reordered))
        assertEquals(listOf("tail"), filter.emit(ImmutableRows(listOf(hidden, "tail"))).toList())
    }

    @Test fun longScrollDoesNotRereadOldCaptionsAfterCacheRotation() {
        val filter = filter("append")
        val rows = ImmutableRows(List(10_000) { Row(model(item("hello", it.toString()))) })
        val first = (rows[0] as Row).A00.A08.first().A04.A00
        assertSame(rows, filter.emit(rows))
        val next = ImmutableRows(rows + Row(model(item("new", "last"))))
        assertSame(next, filter.emit(next))
        assertEquals(1, first.reads)
    }

    fun interface Flow {
        fun collect(collector: Collector, continuation: Any): Any
    }
    fun interface Collector {
        fun emit(page: Page, continuation: Any): Any
    }

    @Test fun repeatedEmissionsAreForwardedExactlyOnceWithOriginalContinuation() {
        val rows = ImmutableRows(listOf(Row(model(item("这", "1"))), "tail"))
        val token = Any()
        val result = Any()
        val source = Flow { collector, continuation ->
            assertSame(token, continuation)
            for (flag in 1..3) {
                assertSame(result, collector.emit(Page(0, 1, 3, 2, 4, 5, rows, 7, flag), token))
            }
            result
        }
        val flow = wrapFlow(source, Flow::class.java, Collector::class.java, filter()) as Flow
        val received = mutableListOf<Page>()
        val returned = flow.collect(Collector { state, continuation ->
            assertSame(token, continuation)
            received += state
            result
        }, token)
        assertSame(result, returned)
        assertEquals(listOf(1, 2, 3), received.map { it.A08 })
        assertTrue(received.all { it.A06 === received.first().A06 })
    }

    @Test fun openedPostAndFallbackSurviveWhileBlockedRepliesAreRemoved() {
        val filter = filter()
        val opened = item("这", "a")
        val other = item("这", "b")
        val row = Container(model(opened, other), 0, "token")
        val rows = listOf(null, row, Container(model(other), 1, "empty"))
        for (id in listOf("a", null)) {
            val filtered = filter.replies(rows, id) as List<*>
            assertEquals(2, filtered.size)
            assertNull(filtered[0])
            assertEquals(listOf(opened), (filtered[1] as Container).A00.A08)
        }
        assertEquals(0, opened.A04.A00.reads)
        val clean = listOf(Container(model(opened), 0, "keep"))
        assertSame(clean, filter.replies(clean, "a"))
    }
}
