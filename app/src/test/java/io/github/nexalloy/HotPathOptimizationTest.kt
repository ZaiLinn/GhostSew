package io.github.nexalloy

import io.github.nexalloy.morphe.youtube.shared.ViewIdDispatcher
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import java.lang.reflect.Member
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

class HotPathOptimizationTest {

    private val defaultInstaller = ScopedHook.hookInstaller

    @AfterEach
    fun restoreHookInstaller() {
        ScopedHook.hookInstaller = defaultInstaller
        ScopedHook.activeScopeCount.remove()
    }

    @Test
    fun `one-sided callbacks preserve depth and release outer arguments`() {
        val state = ScopedScopeState<String>()
        val dispatcher = ScopedInnerDispatcher<String>()
        val depths = mutableListOf<Int>()
        dispatcher.register(ScopedInnerEntry(state, null) { _, depth, _ -> depths.add(depth) })
        repeat(2) {
            state.enter("outer")
            dispatcher.dispatchBefore("a")
            dispatcher.dispatchBefore("b")
            dispatcher.dispatchAfter("b")
            dispatcher.dispatchAfter("a")
            state.exit()
            assertEquals(null, state.outerParam.get())
        }
        assertEquals(listOf(1, 0, 1, 0), depths)
    }

    private object SampleHost {
        @JvmStatic
        fun sharedInnerTarget() {}
    }

    @Test
    fun `dispatcherFor installs only one underlying hook per Member and isolates scopes`() {
        var installCount = 0
        ScopedHook.hookInstaller = { _, _ -> installCount++ }

        val innerMember: Member = SampleHost::class.java.getDeclaredMethod("sharedInnerTarget")
        val d1 = ScopedHook.dispatcherFor(innerMember)
        val d2 = ScopedHook.dispatcherFor(innerMember)
        assertSame(d1, d2)
        assertEquals(1, installCount, "Same inner Member must only be hooked once in Xposed")

        val dispatcher = ScopedInnerDispatcher<String>()
        val firstState = ScopedScopeState<String>()
        val secondState = ScopedScopeState<String>()
        val events = mutableListOf<String>()

        dispatcher.register(
            ScopedInnerEntry(
                state = firstState,
                before = { _, depth, _ -> events += "first:before:$depth" },
                after = { _, depth, _ -> events += "first:after:$depth" },
            )
        )
        dispatcher.register(
            ScopedInnerEntry(
                state = secondState,
                before = { _, depth, _ -> events += "second:before:$depth" },
                after = { _, depth, _ -> events += "second:after:$depth" },
            )
        )

        // Fast-path: when no outer scope is active, inner calls must do nothing.
        dispatcher.dispatchBefore("inner")
        dispatcher.dispatchAfter("inner")
        assertTrue(events.isEmpty())

        // Activate only secondState: firstState must remain silent, and nested reentrancy must track innerDepth.
        secondState.enter("outer-2")
        dispatcher.dispatchBefore("inner")
        dispatcher.dispatchBefore("inner")
        dispatcher.dispatchAfter("inner")
        dispatcher.dispatchAfter("inner")
        secondState.exit()

        assertEquals(
            listOf(
                "second:before:0",
                "second:before:1",
                "second:after:1",
                "second:after:0",
            ),
            events
        )
        assertEquals(0, ScopedHook.activeScopeCount.get())

        // Verify LIFO after ordering when both scopes are active simultaneously.
        events.clear()
        firstState.enter("outer-1")
        secondState.enter("outer-2")
        dispatcher.dispatchBefore("inner")
        dispatcher.dispatchAfter("inner")
        secondState.exit()
        firstState.exit()
        assertEquals(
            listOf("first:before:0", "second:before:0", "second:after:0", "first:after:0"),
            events
        )
    }

    @Test
    fun `reentrant outer scope preserves outer frame across nested calls`() {
        val dispatcher = ScopedInnerDispatcher<String>()
        val scopeState = ScopedScopeState<String>()
        val seenOuters = mutableListOf<String>()

        dispatcher.register(
            ScopedInnerEntry(
                state = scopeState,
                before = { outer, _, _ -> seenOuters += outer },
                after = { _, _, _ -> },
            )
        )

        scopeState.enter("outer-1")
        dispatcher.dispatchBefore("inner")
        dispatcher.dispatchAfter("inner")

        scopeState.enter("outer-2")
        dispatcher.dispatchBefore("inner")
        dispatcher.dispatchAfter("inner")
        scopeState.exit()

        // outer-1 must still be restored after nested outer-2 exits!
        dispatcher.dispatchBefore("inner")
        dispatcher.dispatchAfter("inner")
        scopeState.exit()

        assertEquals(listOf("outer-1", "outer-2", "outer-1"), seenOuters)
        assertEquals(0, ScopedHook.activeScopeCount.get())
    }

    @Test
    fun `ViewIdDispatcher skips zero resource IDs and ignores null or non-View results`() {
        val dispatcher = ViewIdDispatcher()
        assertFalse(dispatcher.register(0) {})
        assertTrue(dispatcher.register(101) {})
        // Null and non-View objects must safely no-op without throwing ClassCastException.
        dispatcher.dispatch(101, null)
        dispatcher.dispatch(101, "not-a-view")
    }
}
