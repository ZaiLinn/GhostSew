package io.github.nexalloy.revanced.twitch

import java.util.Collections
import kotlin.jvm.internal.Intrinsics
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

class TwitchPatchesAuditTest {
    private interface FakeEnumEntries : List<String>

    @Test
    fun `QualityLockState ignores pre-lock changes, retries failures, respects manual changes, and resets on load`() {
        val state = QualityLockState<Any>()
        val player = Any()
        val otherPlayer = Any()

        // Initial state allows apply before any load() callback.
        assertNull(state.phase(player))
        assertTrue(state.shouldApply(player))

        // External quality changes before lock (both pre-load and during PENDING) do not block apply.
        state.onExternalQualityChange(player)
        assertTrue(state.shouldApply(player))

        state.onLoad(player)
        assertEquals(QualityLockPhase.PENDING, state.phase(player))
        assertTrue(state.shouldApply(player))

        state.onExternalQualityChange(player)
        assertEquals(QualityLockPhase.PENDING, state.phase(player))
        assertTrue(state.shouldApply(player))

        // Failed apply (markLocked not called) keeps player PENDING so subsequent callbacks retry.
        assertTrue(state.shouldApply(player))

        // Successful apply marks the player LOCKED and stops further auto-locking.
        state.markLocked(player)
        assertEquals(QualityLockPhase.LOCKED, state.phase(player))
        assertFalse(state.shouldApply(player))
        assertTrue(state.shouldApply(otherPlayer))

        // Manual quality/auto change after LOCKED transitions to MANUAL and stays unlocked.
        state.onExternalQualityChange(player)
        assertEquals(QualityLockPhase.MANUAL, state.phase(player))
        assertFalse(state.shouldApply(player))

        // Starting a new stream resets MANUAL back to PENDING.
        state.onLoad(player)
        assertEquals(QualityLockPhase.PENDING, state.phase(player))
        assertTrue(state.shouldApply(player))

        // Starting a new stream also resets LOCKED back to PENDING.
        state.markLocked(player)
        assertFalse(state.shouldApply(player))
        state.onLoad(player)
        assertEquals(QualityLockPhase.PENDING, state.phase(player))
        assertTrue(state.shouldApply(player))
    }

    @Test
    fun `wrapEnumEntriesProxy handles Object methods, list delegation, and unwraps exceptions`() {
        val filtered = Collections.unmodifiableList(listOf("A", "B"))
        val proxy = wrapEnumEntriesProxy(
            requireNotNull(FakeEnumEntries::class.java.classLoader),
            FakeEnumEntries::class.java,
            filtered,
        ) as FakeEnumEntries

        assertTrue(proxy.equals(proxy))
        assertTrue(Intrinsics.areEqual(proxy, proxy))
        assertTrue(proxy == listOf("A", "B"))
        assertTrue(listOf("A", "B") == proxy)
        assertFalse(proxy == listOf("A"))
        assertFalse(proxy.equals(null))
        assertFalse(Intrinsics.areEqual(proxy, null))
        assertEquals(listOf("A", "B").hashCode(), proxy.hashCode())
        assertEquals(listOf("A", "B").toString(), proxy.toString())

        assertEquals(2, proxy.size)
        assertEquals("A", proxy[0])
        assertTrue(proxy.contains("B"))

        assertFailsWith<IndexOutOfBoundsException> {
            proxy[99]
        }
    }
}
