package app.morphe.extension.shared.patches

import app.morphe.extension.shared.patches.ElementHostsPatch.HostAdapter
import app.morphe.extension.shared.patches.ElementHostsPatch.TextContentInterface
import kotlin.concurrent.thread
import kotlin.test.*

class ElementHostsTest {
    @Test
    fun lithoTextAdaptersSupportSubclassesAndDirectImplementations() {
        val adapter = HostAdapter(TextContentInterface::class.java)
        val direct = TextContentInterface { listOf("direct") }
        assertSame(direct, adapter.get(direct))
        assertNull(adapter.get(null))
        assertNull(adapter.get("unregistered"))
        adapter.register(CharSequence::class.java) { value ->
            TextContentInterface { listOf(value as CharSequence) }
        }
        assertTrue(adapter.matches(StringBuilder()))
        assertEquals("text", adapter.get("text")!!.patch_getTextItems().single())
        assertFalse(adapter.matches(1))
    }

    @Test
    fun nestedProcessorScopesRestoreThePreviousElementAndReleaseItOnExit() {
        val outer = Any()
        val inner = Any()
        ElementHostsPatch.setProcessorElement(outer, "lockup.eml-fe|123".toByteArray())
        ElementHostsPatch.setProcessorElement(inner, "shelf.eml-fe|456".toByteArray())
        val saved = ElementHostsPatch.swapRunningProcessor(outer)
        try {
            val previous = ElementHostsPatch.swapRunningProcessor(inner)
            assertSame(outer, previous)
            assertEquals("shelf.eml-fe", ElementHostsPatch.getRunningProcessorContext()?.patch_getIdentifier())
            ElementHostsPatch.swapRunningProcessor(previous)
            assertEquals("lockup.eml-fe", ElementHostsPatch.getRunningProcessorContext()?.patch_getIdentifier())
            var isolated = false
            thread { isolated = ElementHostsPatch.getRunningProcessorContext() == null }.join()
            assertTrue(isolated)
        } finally {
            ElementHostsPatch.swapRunningProcessor(saved)
        }
        assertNull(ElementHostsPatch.getRunningProcessorContext())
    }
}
