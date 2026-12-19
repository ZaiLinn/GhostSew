package app.morphe.extension.youtube.patches

import app.morphe.extension.youtube.patches.LocalQueuePatch.Item
import kotlin.test.*

class LocalQueueTest {
    @Test fun firstItemWaitsForMatchingPlaybackEvenWhenReordered() {
        val first = Item("first", null, null)
        val next = Item("next", null, null)
        val queue = mutableListOf(next, first)
        assertFalse(LocalQueuePatch.consumeFirst(queue, first, "unrelated"))
        assertEquals(2, queue.size)
        assertTrue(LocalQueuePatch.consumeFirst(queue, first, "first"))
        assertFalse(LocalQueuePatch.consumeFirst(queue, first, "first"))
        assertSame(next, queue.single())
    }

    @Test fun failedOrRemovedRequestDoesNotConsumeANewCopy() {
        val queue = mutableListOf(Item("first", null, null))
        assertFalse(LocalQueuePatch.consumeFirst(queue, null, "first"))
        assertFalse(LocalQueuePatch.consumeFirst(queue, Item("first", null, null), "first"))
        assertEquals(1, queue.size)
    }
}
