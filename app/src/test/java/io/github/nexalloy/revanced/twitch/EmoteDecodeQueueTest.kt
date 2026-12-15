package io.github.nexalloy.revanced.twitch

import kotlin.test.*

class EmoteDecodeQueueTest {
    private val workers = EmoteDecodeQueue.WORKERS
    private val firstOverflow = workers + EmoteDecodeQueue.CAPACITY

    @Test fun `burst limits workers and backlog then resumes every live layer once`() {
        val queue = EmoteDecodeQueue()
        val slots = List(100) { EmoteDecodeSlot() }
        val started = mutableSetOf<Int>()
        var completed = 0
        fun submit(index: Int) {
            queue.submit(slots[index], { true }, { submit(index) }) {
                assertTrue(started.add(index))
                assertTrue(started.size - completed <= workers)
                true
            }
        }
        slots.indices.forEach(::submit)
        assertEquals(4, started.size)
        assertEquals(slots.size - firstOverflow, slots.count { it.retry != null })
        repeat(slots.size) {
            assertTrue(completed < started.size)
            completed++
            queue.complete()
        }
        assertEquals(slots.size, started.size)
        assertTrue(slots.all { it.retry == null })
    }

    @Test fun `full queue drops stale rows and respects cancelled overflow`() {
        val queue = EmoteDecodeQueue()
        val slots = List(firstOverflow + 2) { EmoteDecodeSlot() }
        val started = mutableListOf<Int>()
        var attached = true
        for (index in 0..firstOverflow) {
            queue.submit(slots[index], { attached }, { fail("cancelled retry") }) {
                started.add(index)
                true
            }
        }
        assertNotNull(slots[firstOverflow].retry)
        attached = false
        slots[firstOverflow].cancel()
        queue.submit(slots.last(), { true }, { fail("stale rows should free space") }) {
            started.add(slots.lastIndex)
            true
        }
        queue.complete()
        assertEquals((0 until workers).toList() + slots.lastIndex, started)
    }

    @Test fun `scrolling back resumes a layer without decoding its stale request`() {
        val queue = EmoteDecodeQueue()
        repeat(workers) { queue.submit(EmoteDecodeSlot(), { true }, {}) { true } }
        val slot = EmoteDecodeSlot()
        val started = mutableListOf<Int>()
        fun bind() {
            val generation = slot.generation
            queue.submit(slot, { generation == slot.generation }, {}) {
                started.add(generation)
                true
            }
        }
        bind()
        slot.cancel()
        bind()
        queue.complete()
        assertEquals(listOf(1), started)
    }

    @Test fun `skipped work and synchronous cache retry do not consume workers`() {
        val queue = EmoteDecodeQueue()
        val slot = EmoteDecodeSlot()
        var started = 0
        queue.submit(slot, { true }, {}) {
            queue.submit(slot, { true }, {}) { started++; true }
            false
        }
        repeat(workers - 1) { queue.submit(EmoteDecodeSlot(), { true }, {}) { started++; true } }
        assertEquals(workers, started)
    }
}
