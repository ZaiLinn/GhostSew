package app.morphe.extension.shared.patches.components

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

class LithoLazyReadTest {
    private val context = object : ContextInterface {
        override fun patch_getIdentifier() = "button"
        override fun patch_getPathBuilder() = StringBuilder("button|")
        override fun patch_getHeightConstraint(): Int? = null
        override fun patch_getHorizontalCollectionSwipeProtector(): Any? = null
    }

    private class Reader(val id: String?, val text: String?) : LithoFilterPatch.ElementReader {
        var reads = 0
        var encodes = 0
        override fun accessibilityId(button: Any) = id.also { reads++ }
        override fun accessibilityText(button: Any) = text.also { reads++ }
        override fun bytes(element: Any) = (element as? ByteArray).also { encodes++ }
    }

    private fun parameters(reader: Reader, button: Any?, element: Any?) =
        LithoFilterPatch.LithoFilterParameters(context, "button", StringBuilder("button|"), button, reader, element)

    @Test
    fun pathRejectionSkipsBothEncodingAndButtonReads() {
        val filter = object : Filter() {
            override fun acceptsMatch(identifier: String, path: CharSequence, group: StringFilterGroup,
                                      type: FilterContentType, index: Int) = index == 0
        }
        val group = StringFilterGroup(null, "button")
        val reader = Reader("id", "label")
        val params = parameters(reader, Any(), byteArrayOf(1))
        assertEquals(false, params.matches(filter, group, Filter.FilterContentType.PATH, 4))
        assertEquals(0, reader.reads + reader.encodes)
        assertEquals(true, params.matches(filter, group, Filter.FilterContentType.PATH, 0))
        assertEquals(1, reader.encodes)
        assertEquals(2, reader.reads)
    }

    @Test
    fun rendererAwareRejectionUsesTheOriginalContextBeforeReadingTheBuffer() {
        val filter = object : Filter() {
            override fun acceptsMatch(
                context: ContextInterface, identifier: String, path: CharSequence,
                group: StringFilterGroup, type: FilterContentType, index: Int
            ): Boolean {
                assertSame(this@LithoLazyReadTest.context, context)
                return false
            }
        }
        val reader = Reader("id", "label")
        val parameters = parameters(reader, Any(), byteArrayOf(1))
        assertEquals(false, parameters.matches(filter, StringFilterGroup(null, "button"), Filter.FilterContentType.PATH, 0))
        assertEquals(0, reader.reads + reader.encodes)
    }

    @Test
    fun readsOnceOnlyWhenRequested() {
        val reader = Reader("id", "label")
        val bytes = byteArrayOf(1)
        val params = parameters(reader, Any(), bytes)
        assertEquals(0, reader.reads)
        repeat(3) { assertEquals("id|label", params.accessibility()) }
        assertEquals(2, reader.reads)
        assertEquals(0, reader.encodes)
        repeat(3) { assertSame(bytes, params.buffer()) }
        assertEquals(1, reader.encodes)
    }

    @Test
    fun absentValuesPreserveFilterInput() {
        val reader = Reader("id", " ")
        val params = parameters(reader, null, null)
        assertEquals("", params.accessibility())
        assertEquals(0, params.buffer().size)
        assertEquals(0, reader.reads + reader.encodes)
        val other = parameters(reader, Any(), Any())
        assertEquals("id", other.accessibility())
        repeat(2) { assertEquals(0, other.buffer().size) }
        assertEquals(1, reader.encodes)
        assertEquals("null|label", parameters(Reader(null, "label"), Any(), null).accessibility())
    }

    @Test
    fun registryPreservesOrderWhenClearingExpiredEntries() {
        val registry = LithoFilterPatch.WeakRegistry<Any>()
        val items = List(33) { Any() }
        items.take(32).forEach(registry::add)
        registry.entries[5].clear()
        registry.add(items.last())
        assertEquals(items.filterIndexed { index, _ -> index != 5 }, registry.entries.map { it.get() })
    }
}
