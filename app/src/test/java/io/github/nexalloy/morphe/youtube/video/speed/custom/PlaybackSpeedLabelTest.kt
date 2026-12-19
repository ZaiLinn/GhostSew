package io.github.nexalloy.morphe.youtube.video.speed.custom

import java.text.DecimalFormatSymbols
import kotlin.test.*

class PlaybackSpeedLabelTest {
    @Test fun nonPresetSpeedUsesTheLocalMenuFormat() {
        val decimal = DecimalFormatSymbols.getInstance().decimalSeparator
        assertEquals("1${decimal}37", missingSpeedLabel(1.37f))
        assertEquals("2${decimal}0", missingSpeedLabel(2f))
    }

    @Test fun invalidSpeedDoesNotCreateALabel() {
        for (speed in listOf(0f, -1f, Float.NaN, Float.POSITIVE_INFINITY)) {
            assertNull(missingSpeedLabel(speed))
        }
    }
}
