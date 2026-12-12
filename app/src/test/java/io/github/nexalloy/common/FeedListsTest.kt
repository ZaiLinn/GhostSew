package io.github.nexalloy.common

import java.util.LinkedList
import org.junit.jupiter.api.Test
import kotlin.test.*

class FeedListsTest {
    @Test fun unchangedFeedRetainsIdentityAndSkipsPlaceholders() {
        val feed = listOf(null, 1, 2, 3, null)
        var visits = 0
        assertNull(feed.changedFeedOrNull { visits++; it })
        assertEquals(3, visits)
    }

    @Test fun removesAndReplacesWithoutLosingNullsOrRecheckingPrefix() {
        val original = String(charArrayOf('a'))
        val replacement = String(charArrayOf('a'))
        val rows = listOf(1, null, original, 2, null, 3)
        for (input in listOf(rows, LinkedList(rows))) {
            var visits = 0
            val result = input.changedFeedOrNull {
                visits++
                when (it) {
                    original -> replacement
                    2 -> null
                    else -> it
                }
            }!!
            assertEquals(4, visits)
            assertSame(replacement, result[2])
            assertSame(original, input[2])
            assertEquals(listOf<Any?>(1, null, replacement, null, 3), result.toList())
        }
        assertTrue(listOf(1, 2).changedFeedOrNull { null }!!.isEmpty())
    }
}
