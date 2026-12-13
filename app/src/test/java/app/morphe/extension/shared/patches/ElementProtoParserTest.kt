package app.morphe.extension.shared.patches

import java.util.concurrent.FutureTask
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertNull
import kotlin.test.assertSame

class ElementProtoParserTest {
    @Test
    fun converterOnlyReusesNextIdenticalBufferOnItsOwnThread() {
        val input = byteArrayOf(1)
        val output = byteArrayOf(2)
        fun convert() {
            ElementProtoParserPatch.onRenderNextCheck()
            assertNull(ElementProtoParserPatch.getHookedElement(input))
            ElementProtoParserPatch.setHookedElement(input, output)
        }
        convert()
        val other = FutureTask {
            assertNull(ElementProtoParserPatch.getHookedElement(input))
            convert()
            assertSame(output, ElementProtoParserPatch.getHookedElement(input))
        }
        thread { other.run() }
        other.get()
        assertSame(output, ElementProtoParserPatch.getHookedElement(input))
        assertNull(ElementProtoParserPatch.getHookedElement(input))
        convert()
        assertNull(ElementProtoParserPatch.getHookedElement(input.copyOf()))
        assertNull(ElementProtoParserPatch.getHookedElement(input))
        convert()
        ElementProtoParserPatch.onRenderNextCheck()
        assertNull(ElementProtoParserPatch.getHookedElement(input))
        ElementProtoParserPatch.setHookedElement(input, output)
        assertSame(output, ElementProtoParserPatch.getHookedElement(input))
    }
}
