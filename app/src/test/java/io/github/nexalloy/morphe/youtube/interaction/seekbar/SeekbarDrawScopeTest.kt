package io.github.nexalloy.morphe.youtube.interaction.seekbar

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SeekbarDrawScopeTest {
    private data class Paint(val color: Int)

    @Test
    fun nestedDrawRestoresOnlyTheOuterPaint() {
        val scope = SeekbarDrawScope<Paint>()
        val outer = Paint(1)
        val inner = Paint(1)
        scope.enter()
        scope.record(outer)
        assertFalse(scope.matches(inner))
        scope.enter()
        scope.record(inner)
        assertFalse(scope.matches(outer))
        assertTrue(scope.matches(inner))
        scope.exit()
        assertTrue(scope.matches(outer))
        assertFalse(scope.matches(inner))
        scope.exit()
        assertFalse(scope.matches(outer))
    }

    @Test
    fun fallbackCircleAndUnrelatedDrawsPassThrough() {
        val scope = SeekbarDrawScope<Paint>()
        val paint = Paint(1)
        scope.record(paint)
        repeat(2) {
            scope.enter()
            assertFalse(scope.matches(paint))
            scope.record(paint)
            scope.drawingThumb = true
            assertFalse(scope.matches(paint))
            scope.drawingThumb = false
            assertTrue(scope.matches(paint))
            scope.exit()
        }
    }
}
