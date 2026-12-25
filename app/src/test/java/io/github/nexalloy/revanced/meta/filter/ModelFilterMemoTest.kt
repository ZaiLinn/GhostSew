package io.github.nexalloy.revanced.meta.filter

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ModelFilterMemoTest {
    @Test
    fun identityMemoSeparatesEqualButDistinctInstances() {
        val memo = ModelFilter.IdentityMemo<String>(8)
        val a = String(charArrayOf('i', 'g'))
        val b = String(charArrayOf('i', 'g'))
        assert(a == b && a !== b)
        memo.put(a, "A")
        memo.put(b, "B")
        assertEquals("A", memo.get(a))
        assertEquals("B", memo.get(b))
        assertNull(memo.get("different"))
    }

    @Test
    fun identityMemoHandlesNullKeysAndRotatesWithinLimit() {
        val memo = ModelFilter.IdentityMemo<String>(2)
        memo.put(null, "ignored")
        assertNull(memo.get(null))
        val k1 = Any()
        val k2 = Any()
        val k3 = Any()
        val k4 = Any()
        memo.put(k1, "one")
        memo.put(k2, "two")
        memo.put(k3, "three") // rotates current -> previous
        assertEquals("two", memo.get(k2))
        assertEquals("three", memo.get(k3))
        memo.put(k4, "four")
        // Overflow and rotation must never throw and latest keys stay retrievable.
        assertEquals("four", memo.get(k4))
    }
}
