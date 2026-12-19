package app.morphe.extension.youtube.patches

import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ForceOriginalAudioPatchTest {

    @BeforeEach
    fun resetState() {
        ForceOriginalAudioPatch.onAppBackgrounded()
    }

    @Test
    fun disablesAtInitialNormalSpeed() {
        assertFalse(ForceOriginalAudioPatch.keepVideoFormatsMaxFrameRate(1.0f))
        assertFalse(ForceOriginalAudioPatch.keepVideoFormatsMaxFrameRate(0.5f))
    }

    @Test
    fun keepsFrameRateAfterFasterPlayback() {
        assertFalse(ForceOriginalAudioPatch.keepVideoFormatsMaxFrameRate(1.0f))
        assertTrue(ForceOriginalAudioPatch.keepVideoFormatsMaxFrameRate(2.0f))
        assertTrue(ForceOriginalAudioPatch.keepVideoFormatsMaxFrameRate(1.0f))
        assertTrue(ForceOriginalAudioPatch.keepVideoFormatsMaxFrameRate(0.5f))
    }

    @Test
    fun resetsWhenAppReturnsFromBackground() {
        assertTrue(ForceOriginalAudioPatch.keepVideoFormatsMaxFrameRate(1.5f))
        assertTrue(ForceOriginalAudioPatch.keepVideoFormatsMaxFrameRate(1.0f))

        ForceOriginalAudioPatch.onAppBackgrounded()

        assertFalse(ForceOriginalAudioPatch.keepVideoFormatsMaxFrameRate(1.0f))
        assertTrue(ForceOriginalAudioPatch.keepVideoFormatsMaxFrameRate(2.0f))
        assertTrue(ForceOriginalAudioPatch.keepVideoFormatsMaxFrameRate(1.0f))
    }
}
