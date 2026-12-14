package app.morphe.extension.youtube.videoplayer

import android.view.View
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PlayerOverlayLayoutTest {
    private val state = PlayerOverlayButton.LayoutState()

    @Test
    fun synchronizedHiddenFramesSkipWorkUntilControlsReturn() {
        assertTrue(state.needsRefresh())
        state.synced(View.VISIBLE, 1f, 4)
        assertFalse(state.needsRefresh())
        assertFalse(state.canSkip(View.VISIBLE, 0.5f, 4))
        assertFalse(state.canSkip(View.VISIBLE, 0f, 4))
        state.synced(View.VISIBLE, 0f, 4)
        repeat(7200) { assertTrue(state.canSkip(View.VISIBLE, 0f, 4)) }
        state.invalidate()
        assertTrue(state.canSkip(View.VISIBLE, 0f, 4))
        assertFalse(state.canSkip(View.VISIBLE, 0.01f, 4))
        assertTrue(state.needsRefresh())
        state.synced(View.VISIBLE, 0.01f, 4)
        assertFalse(state.canSkip(View.VISIBLE, 0.01f, 4))
        assertFalse(state.needsRefresh())
    }

    @Test
    fun hiddenButtonsStillReceiveVisibilityChangesNewButtonsAndReattachment() {
        state.synced(View.INVISIBLE, 1f, 0)
        assertTrue(state.canSkip(View.INVISIBLE, 1f, 0))
        assertFalse(state.canSkip(View.INVISIBLE, 1f, 1))
        assertFalse(state.canSkip(View.GONE, 1f, 0))
        assertFalse(state.canSkip(View.VISIBLE, 1f, 0))
        state.reset()
        assertFalse(state.canSkip(View.INVISIBLE, 1f, 0))
        assertTrue(state.needsRefresh())
    }

    @Test
    fun visibleButtonsKeepFollowingPlayerAndRefreshAfterLayout() {
        state.synced(View.VISIBLE, 1f, 3)
        assertFalse(state.canSkip(View.VISIBLE, 1f, 3))
        assertFalse(state.needsRefresh())
        state.invalidate()
        assertTrue(state.needsRefresh())
        state.synced(View.VISIBLE, 1f, 3)
        assertFalse(state.needsRefresh())
    }
}
