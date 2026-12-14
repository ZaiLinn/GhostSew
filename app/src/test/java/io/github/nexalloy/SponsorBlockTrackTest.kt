package io.github.nexalloy

import io.github.nexalloy.morphe.youtube.layout.sponsorblock.SponsorBarRect
import io.github.nexalloy.morphe.youtube.layout.sponsorblock.renderedTrackField
import io.github.nexalloy.morphe.youtube.layout.sponsorblock.seekbarOnDrawFingerprint
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.luckypray.dexkit.DexKitBridge

class SponsorBlockTrackTest {
    @Test
    fun `read animated track rather than chapter marker rectangle on YouTube 21_45_82`() {
        System.loadLibrary("dexkit")
        DexKitBridge.create("binaries/com.google.android.youtube_21.45.82.apk").use { bridge ->
            with(bridge) {
                assertEquals("Ljta;->onDraw(Landroid/graphics/Canvas;)V", seekbarOnDrawFingerprint().descriptor)
                assertEquals("Ljta;->ab:Landroid/graphics/Rect;", renderedTrackField().descriptor)
                assertEquals("Ljta;->l:Landroid/graphics/Rect;", SponsorBarRect().descriptor)
            }
        }
    }
}
