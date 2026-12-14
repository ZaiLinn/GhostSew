package io.github.nexalloy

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
}
