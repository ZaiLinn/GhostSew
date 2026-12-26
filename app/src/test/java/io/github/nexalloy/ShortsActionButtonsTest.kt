package io.github.nexalloy

import app.morphe.extension.youtube.patches.ShortsActionButtonsPatch.Geometry
import io.github.nexalloy.morphe.youtube.layout.shortsactionbuttons.ReelWatchFragmentCreateViewFingerprint
import io.github.nexalloy.morphe.youtube.layout.shortsactionbuttons.SetClearScreenStateFingerprint
import io.github.nexalloy.morphe.youtube.layout.shortsactionbuttons.ShortsFragmentViewCreatedFingerprint
import io.github.nexalloy.morphe.youtube.layout.shortsactionbuttons.clearScreenActiveStateField
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.luckypray.dexkit.DexKitBridge

class ShortsActionButtonsTest {
    @Test
    fun `clear screen hooks match YouTube 21_45_82`() {
        System.loadLibrary("dexkit")
        DexKitBridge.create("binaries/com.google.android.youtube_21.45.82.apk").use { bridge ->
            with(bridge) {
                ShortsFragmentViewCreatedFingerprint()
                val setter = SetClearScreenStateFingerprint()
                assertEquals(ReelWatchFragmentCreateViewFingerprint().declaredClassName, setter.declaredClassName)
                assertEquals("Latoy;->ad(Lblty;)V", setter.descriptor)
                assertEquals("Lblty;->c:Lblty;", clearScreenActiveStateField().descriptor)
                assertEquals(clearScreenActiveStateField().typeName, setter.paramTypeNames.single())
            }
        }
    }

    @Test
    fun `action pitch follows median gap above sound button`() {
        // Like, Dislike, Comment, Share, Remix spaced 64px apart; Sound has a larger 80px gap.
        val tops = intArrayOf(360, 424, 488, 552, 616, 696)
        assertEquals(64, Geometry.computeActionPitch(tops, 50, 44, 88))
    }

    @Test
    fun `column aligns horizontally and vertically above like button with matching pitch`() {
        val x = Geometry.computeColumnX(1008f, 96, 1080)
        assertEquals(960f, x)

        // Two buttons (Clear Screen + Download), pitch=64, layoutHeight=48+16+48=112, header minY=140.
        val y = Geometry.computeColumnY(360, 2, 64, 112, 140f, 900)
        assertEquals(232f, y)
    }

    @Test
    fun `column clamps below header menu when screen is tight`() {
        val y = Geometry.computeColumnY(220, 2, 64, 112, 140f, 900)
        assertEquals(140f, y)
    }
}
