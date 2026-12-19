/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6375
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.patches

import kotlin.test.*

class HiddenElementTest {
    private val original = byteArrayOf(1, 2, 3)
    private val hooked = byteArrayOf(4, 5)

    private fun checkElement() {
        ElementProtoParserPatch.onRenderNextCheck()
        assertNull(ElementProtoParserPatch.getHookedElement(original))
        ElementProtoParserPatch.setHookedElement(original, hooked)
    }

    @Test
    fun checkedElementKeepsItsBytes() {
        checkElement()
        assertSame(hooked, ElementProtoParserPatch.getHookedElement(original))
    }

    @Test
    fun hiddenElementHasNoBytes() {
        checkElement()
        assertTrue(ElementProtoParserPatch.hideCheckedElement(hooked))
        assertEquals(0, assertNotNull(ElementProtoParserPatch.getHookedElement(original)).size)
        assertNull(ElementProtoParserPatch.getHookedElement(original))
    }

    @Test
    fun anotherElementIsNotHidden() {
        checkElement()
        assertFalse(ElementProtoParserPatch.hideCheckedElement(hooked.copyOf()))
        assertSame(hooked, ElementProtoParserPatch.getHookedElement(original))
        assertFalse(ElementProtoParserPatch.hideCheckedElement(hooked))
    }

    @Test
    fun readingUnavailableValuesMarksTheContext() {
        val context = assertNotNull(ElementHostsPatch.getElementContext(
            "\u0011lockup.eml-fe|123".toByteArray()))
        assertEquals("lockup.eml-fe", context.patch_getIdentifier())
        assertEquals("lockup.eml-fe|", context.patch_getPathBuilder().toString())
        assertFalse(ElementHostsPatch.isUnknownValueRead(context))
        assertTrue(context.isHomeFeedOrRelatedVideo())
        assertTrue(ElementHostsPatch.isUnknownValueRead(context))
    }
}
