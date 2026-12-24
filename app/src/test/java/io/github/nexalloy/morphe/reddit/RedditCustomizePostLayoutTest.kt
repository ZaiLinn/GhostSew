package io.github.nexalloy.morphe.reddit

import io.github.nexalloy.morphe.reddit.layout.post.MOVED_VOTE_EXTRA
import io.github.nexalloy.morphe.reddit.layout.post.consumeMovedVoteArgs
import io.github.nexalloy.morphe.reddit.layout.post.createRowArrangementProxy
import org.junit.jupiter.api.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class RedditCustomizePostLayoutTest {
    private enum class FakeLayoutDirection {
        Ltr,
        Rtl,
    }

    private interface FakeHorizontalArrangement {
        fun a(): Float
        fun arrange(
            density: Any,
            totalSize: Int,
            sizes: IntArray,
            layoutDirection: FakeLayoutDirection,
            outPositions: IntArray,
        )

        fun unsupported(): Int
    }

    @Test
    fun `createRowArrangementProxy handles spacing, arrange forwarding, and Object methods`() {
        val arrangeMethod = FakeHorizontalArrangement::class.java.getMethod(
            "arrange",
            Any::class.java,
            Int::class.javaPrimitiveType,
            IntArray::class.java,
            FakeLayoutDirection::class.java,
            IntArray::class.java,
        )

        data class ArrangeCall(
            val totalSize: Int,
            val sizes: IntArray,
            val rightToLeft: Boolean,
            val outPositions: IntArray,
        )

        val calls = mutableListOf<ArrangeCall>()
        val proxy = createRowArrangementProxy(
            classLoader = FakeHorizontalArrangement::class.java.classLoader!!,
            arrangementInterface = FakeHorizontalArrangement::class.java,
            arrange = arrangeMethod,
            toStringValue = "FakeRowArrangement",
        ) { totalSize, sizes, rightToLeft, outPositions ->
            calls += ArrangeCall(totalSize, sizes, rightToLeft, outPositions)
            outPositions[0] = if (rightToLeft) totalSize - sizes[0] else 0
            outPositions[1] = if (rightToLeft) 0 else sizes[0]
        } as FakeHorizontalArrangement

        val otherProxy = createRowArrangementProxy(
            classLoader = FakeHorizontalArrangement::class.java.classLoader!!,
            arrangementInterface = FakeHorizontalArrangement::class.java,
            arrange = arrangeMethod,
            toStringValue = "OtherRowArrangement",
        ) { _, _, _, _ -> }

        // RowMeasurePolicy invokes Arrangement.Horizontal's default spacing method (()F).
        assertEquals(0f, proxy.a())

        val ltrSizes = intArrayOf(60, 80)
        val ltrOut = IntArray(2)
        proxy.arrange(Any(), 400, ltrSizes, FakeLayoutDirection.Ltr, ltrOut)
        assertEquals(1, calls.size)
        assertEquals(400, calls[0].totalSize)
        assertSame(ltrSizes, calls[0].sizes)
        assertFalse(calls[0].rightToLeft)
        assertSame(ltrOut, calls[0].outPositions)
        assertContentEquals(intArrayOf(0, 60), ltrOut)

        val rtlSizes = intArrayOf(60, 80)
        val rtlOut = IntArray(2)
        proxy.arrange(Any(), 400, rtlSizes, FakeLayoutDirection.Rtl, rtlOut)
        assertEquals(2, calls.size)
        assertTrue(calls[1].rightToLeft)
        assertContentEquals(intArrayOf(340, 0), rtlOut)

        assertTrue(proxy == proxy)
        assertTrue(kotlin.jvm.internal.Intrinsics.areEqual(proxy, proxy))
        assertFalse(proxy == otherProxy)
        assertFalse(proxy.equals(null))
        assertEquals(System.identityHashCode(proxy), proxy.hashCode())
        assertEquals("FakeRowArrangement", proxy.toString())

        assertFailsWith<UnsupportedOperationException> {
            proxy.unsupported()
        }
    }

    @Test
    fun `consumeMovedVoteArgs renders moved votes once and clears extra before invoking vote`() {
        val extras = mutableMapOf<String, Any?>(
            MOVED_VOTE_EXTRA to arrayOf<Any?>("voteState", "appearance", "oldModifier", "oldComposer", 7),
        )
        val invokedArgs = mutableListOf<Array<Any?>>()
        var extraClearedBeforeInvoke = false

        val firstRendered = consumeMovedVoteArgs(
            readExtra = { extras[MOVED_VOTE_EXTRA] },
            clearExtra = { extras[MOVED_VOTE_EXTRA] = null },
            hideVoteButtons = { false },
            composer = { "commentComposer" },
        ) { args ->
            extraClearedBeforeInvoke = extras[MOVED_VOTE_EXTRA] == null
            invokedArgs += args.copyOf()
        }

        assertTrue(firstRendered)
        assertTrue(extraClearedBeforeInvoke)
        assertNull(extras[MOVED_VOTE_EXTRA])
        assertEquals(1, invokedArgs.size)
        assertContentEquals(
            arrayOf<Any?>("voteState", "appearance", null, "commentComposer", 0),
            invokedArgs[0],
        )

        // Subsequent button calls (Collapse All, Repost, Share, Mod) must not re-invoke vote.
        var hideCheckCalled = false
        var composerCalled = false
        repeat(4) {
            val renderedAgain = consumeMovedVoteArgs(
                readExtra = { extras[MOVED_VOTE_EXTRA] },
                clearExtra = { extras[MOVED_VOTE_EXTRA] = null },
                hideVoteButtons = {
                    hideCheckCalled = true
                    false
                },
                composer = {
                    composerCalled = true
                    "otherButtonComposer"
                },
            ) { args ->
                invokedArgs += args.copyOf()
            }
            assertFalse(renderedAgain)
        }
        assertFalse(hideCheckCalled)
        assertFalse(composerCalled)
        assertEquals(1, invokedArgs.size)
    }

    @Test
    fun `consumeMovedVoteArgs clears extra even when vote buttons are hidden`() {
        val extras = mutableMapOf<String, Any?>(
            MOVED_VOTE_EXTRA to arrayOf<Any?>("voteState", "appearance", "oldModifier", "oldComposer", 7),
        )
        var voteCalls = 0

        val hiddenResult = consumeMovedVoteArgs(
            readExtra = { extras[MOVED_VOTE_EXTRA] },
            clearExtra = { extras[MOVED_VOTE_EXTRA] = null },
            hideVoteButtons = { true },
            composer = { "commentComposer" },
        ) {
            voteCalls++
        }

        assertFalse(hiddenResult)
        assertEquals(0, voteCalls)
        assertNull(extras[MOVED_VOTE_EXTRA])

        val subsequentResult = consumeMovedVoteArgs(
            readExtra = { extras[MOVED_VOTE_EXTRA] },
            clearExtra = { extras[MOVED_VOTE_EXTRA] = null },
            hideVoteButtons = { false },
            composer = { "repostComposer" },
        ) {
            voteCalls++
        }

        assertFalse(subsequentResult)
        assertEquals(0, voteCalls)
    }
}
