package io.github.nexalloy.revanced.twitch

import kotlin.test.*

class EmoteDecodeQueueTest {
    @Test fun `burst limits workers and backlog then resumes every live layer once`() {
        val queue = EmoteDecodeQueue()
        val slots = List(100) { EmoteDecodeSlot() }
        val started = mutableSetOf<Int>()
        var completed = 0
        fun submit(index: Int) {
            queue.submit(slots[index], { true }, { submit(index) }) {
                assertTrue(started.add(index))
                assertTrue(started.size - completed <= 2)
                true
            }
        }
        slots.indices.forEach(::submit)
        assertEquals(2, started.size)
        assertEquals(66, slots.count { it.retry != null })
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
        val slots = List(36) { EmoteDecodeSlot() }
        val started = mutableListOf<Int>()
        var attached = true
        for (index in 0..34) {
            queue.submit(slots[index], { attached }, { fail("cancelled retry") }) {
                started.add(index)
                true
            }
        }
        assertNotNull(slots[34].retry)
        attached = false
        slots[34].cancel()
        queue.submit(slots[35], { true }, { fail("stale rows should free space") }) {
            started.add(35)
            true
        }
        queue.complete()
        assertEquals(listOf(0, 1, 35), started)
    }

    @Test fun `scrolling back resumes a layer without decoding its stale request`() {
        val queue = EmoteDecodeQueue()
        repeat(2) { queue.submit(EmoteDecodeSlot(), { true }, {}) { true } }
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
        queue.submit(EmoteDecodeSlot(), { true }, {}) { started++; true }
        assertEquals(2, started)
    }
}
