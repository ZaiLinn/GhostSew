package app.morphe.extension.shared.patches.components

import com.google.protobuf.CodedOutputStream
import java.io.ByteArrayOutputStream
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LithoElementRootTest {
    @Test
    fun cssRequiresBothStyleAndClassPropertiesBeforeBlockingChildFiltering() {
        fun field(number: Int): ByteArray {
            val bytes = ByteArrayOutputStream()
            val stream = CodedOutputStream.newInstance(bytes)
            stream.writeByteArray(number, byteArrayOf(1))
            stream.flush()
            return bytes.toByteArray()
        }
        val style = field(484616221)
        val classes = field(503223997)
        assertFalse(LithoFilterPatch.requiresRenderNext(style))
        assertFalse(LithoFilterPatch.requiresRenderNext(classes))
        assertTrue(LithoFilterPatch.requiresRenderNext(classes + style))
    }

    @Test
    fun `typed and template roots qualify for removing the whole item`() {
        assertTrue(LithoFilterPatch.isElementRoot("survey", StringBuilder("survey|")))
        assertTrue(LithoFilterPatch.isElementRoot("survey", StringBuilder("survey|ContainerType|")))
        assertFalse(LithoFilterPatch.isElementRoot("survey", StringBuilder("survey|ContainerType|text|")))
        assertFalse(LithoFilterPatch.isElementRoot("survey", StringBuilder("survey")))
        assertFalse(LithoFilterPatch.isElementRoot("survey", StringBuilder("layout|ContainerType|")))
    }
}
