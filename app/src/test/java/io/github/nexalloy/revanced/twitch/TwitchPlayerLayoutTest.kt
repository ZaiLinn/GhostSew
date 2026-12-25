package io.github.nexalloy.revanced.twitch

import android.content.res.Configuration
import android.view.WindowManager.LayoutParams
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TwitchPlayerLayoutTest {
    @Test fun `only landscape transitions or stale landscape viewports start rotation checks`() {
        assertTrue(shouldStartLandscapeRotation(null, Configuration.ORIENTATION_LANDSCAPE, false))
        assertTrue(shouldStartLandscapeRotation(Configuration.ORIENTATION_PORTRAIT, Configuration.ORIENTATION_LANDSCAPE, false))
        assertFalse(shouldStartLandscapeRotation(Configuration.ORIENTATION_LANDSCAPE, Configuration.ORIENTATION_LANDSCAPE, false))
        assertTrue(shouldStartLandscapeRotation(Configuration.ORIENTATION_LANDSCAPE, Configuration.ORIENTATION_LANDSCAPE, true))
        assertFalse(shouldStartLandscapeRotation(Configuration.ORIENTATION_LANDSCAPE, Configuration.ORIENTATION_PORTRAIT, true))
    }

    @Test fun `portrait return restores only views hidden by the landscape patch once`() {
        val state = LandscapeHiddenState<Any>()
        val metadata = Any()
        val scrim = Any()
        assertFalse(state.consumePortraitRestore(metadata))
        state.markHidden(metadata)
        assertTrue(state.consumePortraitRestore(metadata))
        // Subsequent portrait layout changes must not override host fade-out or collapse.
        assertFalse(state.consumePortraitRestore(metadata))
        state.markHidden(scrim)
        state.clear(scrim)
        assertFalse(state.consumePortraitRestore(scrim))
    }

    @Test fun `play pause heuristic never hijacks tagged non-play centered square buttons`() {
        assertTrue(isPlayPauseControl("player-controls-play-pause", 105, 105, 1135, 1240, 488, true, 2376))
        assertTrue(isPlayPauseControl(null, 105, 105, 1135, 1240, -42, false, 2376))
        assertTrue(isPlayPauseControl(null, 105, 105, 1135, 1240, 488, true, 2376))
        assertFalse(isPlayPauseControl("player-controls-retry", 105, 105, 1135, 1240, 488, true, 2376))
        assertFalse(isPlayPauseControl(null, 105, 80, 1135, 1240, 488, true, 2376))
    }

    @Test fun `before draw anchor skips normal live and VOD layouts while catching transient frames`() {
        // Normal live 1080p landscape layout.
        assertFalse(needsBeforeDrawAnchor(1080, 1080, 488, 593, listOf(964), listOf(1069), false))
        // Normal VOD landscape layout with bottom controls seated above a seekbar.
        assertFalse(needsBeforeDrawAnchor(1080, 1080, 488, 593, listOf(840), listOf(945), false))
        // Collapsed 21px overlay with negative tops.
        assertTrue(needsBeforeDrawAnchor(1080, 21, -42, 63, listOf(-41), listOf(64), true))
        // Stretched overlay whose children are still from the 600px metadata gap.
        assertTrue(needsBeforeDrawAnchor(1080, 1080, 248, 352, listOf(484), listOf(589), false))
        // Oversized portrait-height 1337px commit during rotation.
        assertTrue(needsBeforeDrawAnchor(1080, 1337, 1136, 1241, listOf(1220), listOf(1325), true))
        // Mixed sibling commit: full height reached, but pause is still off-center.
        assertTrue(needsBeforeDrawAnchor(1080, 1080, 616, 721, listOf(964), listOf(1069), false))
    }

    private fun pauseOffsetBeforeDraw(w: Int, h: Int, width: Int, y: Int, top: Int, bottom: Int) =
        controlOffsetBeforeDraw(w, h, width, y, top, bottom, true, false, 63f)

    @Test fun `bottom row stays anchored across partial and full Fabric layouts`() {
        for ((top, bottom) in listOf(-41 to 64, -23 to 46, 484 to 589, 964 to 1069, 1220 to 1325)) {
            val offset = controlOffsetBeforeDraw(2376, 1080, 2376, 0, top, bottom, false, true, 63f)!!
            assertEquals(1017f, (top + bottom) / 2f + offset)
        }
        assertEquals(529.5f, controlOffsetBeforeDraw(2376, 1080, 2376, 0, -42, 63, true, true, 63f))
        assertNull(controlOffsetBeforeDraw(2376, 1080, 2376, 0, 11, 116, false, false, 63f))
        assertNull(controlOffsetBeforeDraw(2376, 1080, 504, 0, 11, 116, false, true, 63f))
    }

    @Test fun `first landscape draw centers pause across transient Fabric heights`() {
        for (top in listOf(1136, 616, -42, 488)) {
            val offset = pauseOffsetBeforeDraw(2376, 1080, 2376, 0, top, top + 105)!!
            assertEquals(540f, top + 52.5f + offset)
        }
        assertNull(pauseOffsetBeforeDraw(1080, 2376, 1080, 0, 200, 305))
        assertNull(pauseOffsetBeforeDraw(2376, 1080, 504, 0, 90, 195))
        assertNull(pauseOffsetBeforeDraw(2376, 1080, 2376, 35, 90, 195))
        assertNull(pauseOffsetBeforeDraw(2376, 1080, 2376, 0, 0, 0))
    }

    @Test fun `collapsed 32_2 controls separate the bottom row from play pause`() {
        fun center(top: Int, bottom: Int, play: Boolean = false, lower: Boolean = false) =
            (top + bottom) / 2f + landscapeControlOffset(21, 1080, top, bottom, play, lower, 63f)
        assertEquals(540f, center(-42, 63, play = true))
        assertEquals(1017f, center(-41, 64, lower = true))
        assertEquals(1017f, center(-23, 46))
        assertEquals(63.5f, center(11, 116))
    }

    @Test fun `ordinary metadata gap keeps original row spacing`() {
        assertEquals(0f, landscapeControlOffset(600, 1080, 11, 116, false, false, 63f))
        assertEquals(240f, landscapeControlOffset(600, 1080, 248, 352, true, false, 63f))
        assertEquals(480f, landscapeControlOffset(600, 1080, 484, 589, false, true, 63f))
    }

    @Test fun `only expanded theatre borrows the default window animation`() {
        val state = TheatreAnimation()
        val rotate = LayoutParams.ROTATION_ANIMATION_ROTATE
        val fade = LayoutParams.ROTATION_ANIMATION_CROSSFADE
        assertNull(state.update(false, rotate))
        assertEquals(fade, state.update(true, rotate))
        assertNull(state.update(true, fade))
        assertEquals(rotate, state.update(false, fade))
        assertNull(state.update(false, fade))
        assertNull(state.update(true, LayoutParams.ROTATION_ANIMATION_SEAMLESS))
        assertEquals(fade, state.update(true, rotate))
        assertNull(state.update(false, LayoutParams.ROTATION_ANIMATION_JUMPCUT))
    }


    @Test fun `rotation corrects the first eligible draw and coalesces layout events`() {
        val checks = RotationChecks()
        assertTrue(checks.enqueue())
        assertFalse(checks.enqueue())
        assertTrue(checks.begin())
        checks.corrected()
        assertFalse(checks.begin())
        // A new Fabric commit can restore the strip, but retries are bounded.
        repeat(2) {
            assertTrue(checks.enqueue())
            assertTrue(checks.begin())
            checks.corrected()
        }
        assertFalse(checks.enqueue())
    }

    @Test fun `early portrait geometry does not exhaust corrections and detach cancels queued work`() {
        val checks = RotationChecks()
        repeat(5) {
            assertTrue(checks.enqueue())
            assertTrue(checks.begin())
        }
        assertTrue(checks.enqueue())
        checks.close()
        assertFalse(checks.begin())
        assertFalse(checks.enqueue())
    }


    @Test fun `fit only the oversized IVS before the portrait chat wrapper is replaced`() {
        assertTrue(oversizedLandscapePlayer(2376, 1080, 0, 0, 2376, 1337))
        assertFalse(oversizedLandscapePlayer(2376, 1080, 0, 0, 2376, 1464))
        assertFalse(oversizedLandscapePlayer(2376, 1080, 0, 0, 2376, 284))
        assertFalse(oversizedLandscapePlayer(2376, 1080, 0, 0, 2376, 1080))
    }

    @Test fun `rejects portrait aspect height on a wide landscape display`() {
        assertTrue(staleLandscapeViewport(2376, 1080, 0, 0, 2376, 1337))
        assertTrue(staleLandscapeViewport(2376, 1080, 0, 0, 2376, 1336))
        assertFalse(staleLandscapeViewport(2376, 1080, 0, 0, 2376, 1202))
        assertFalse(staleLandscapeViewport(2376, 1080, 0, -128, 2376, 1337))
        assertFalse(staleLandscapeViewport(1920, 1080, 0, 0, 1920, 1080))
    }

    @Test fun `detects a collapsed full width landscape viewport after rotation`() {
        assertTrue(staleLandscapeViewport(2376, 1080, 0, 0, 2376, 284))
        assertTrue(staleLandscapeViewport(1584, 720, 0, 0, 1584, 189))
        assertFalse(staleLandscapeViewport(2376, 1080, 0, 0, 2376, 1080))
        assertFalse(staleLandscapeViewport(2376, 1080, 0, 0, 2376, 540))
        assertFalse(staleLandscapeViewport(2376, 1080, 0, 0, 2376, 0))
        assertFalse(staleLandscapeViewport(1080, 2376, 0, 0, 1080, 608))
    }

    @Test fun `accepts centered IVS only inside an already collapsed viewport`() {
        assertTrue(fitsLandscapeStrip(2376, 284, 936, 0, 504, 284))
        assertTrue(fitsLandscapeStrip(2376, 284, 0, 0, 2376, 284))
        assertFalse(fitsLandscapeStrip(2376, 1080, 936, 0, 504, 284))
        assertFalse(fitsLandscapeStrip(2376, 284, 0, 0, 504, 284))
    }

    @Test fun `ignores fitted textures side chat and mini players`() {
        assertFalse(staleLandscapeViewport(2376, 1080, 936, 0, 504, 284))
        assertFalse(staleLandscapeViewport(2376, 1080, 0, 0, 1600, 284))
        assertFalse(staleLandscapeViewport(2376, 1080, 0, 398, 2376, 284))
        assertFalse(staleLandscapeViewport(2376, 1080, 825, 685, 419, 235))
    }

    @Test fun `recognizes a proportional corner frame at different densities`() {
        assertTrue(staleCornerFrame(1080, 608, 0f, 0f, 598, 336))
        assertTrue(staleCornerFrame(720, 405, 0f, 0f, 399, 224))
    }

    @Test fun `keeps centered fit crop letterbox and other aspect ratios`() {
        assertFalse(staleCornerFrame(1080, 608, 241f, 136f, 598, 336))
        assertFalse(staleCornerFrame(1080, 608, 0f, 0f, 1080, 608))
        assertFalse(staleCornerFrame(1080, 608, 0f, 0f, 1080, 455))
        assertFalse(staleCornerFrame(1080, 608, 0f, 0f, 598, 608))
        assertFalse(staleCornerFrame(1080, 608, 0f, 0f, 598, 420))
        assertFalse(staleCornerFrame(608, 1080, 0f, 0f, 336, 598))
        assertFalse(staleCornerFrame(0, 0, 0f, 0f, 0, 0))
    }
}
