package app.morphe.extension.youtube.patches.components

import app.morphe.extension.youtube.patches.utils.ProtoNode
import java.util.Base64
import kotlin.test.*

class LiveChatFilterModeTest {
    private fun continuation(mode: Int): String {
        val filter = ProtoNode.encode { it.writeInt32(1, mode) }
        val parameters = ProtoNode.encode { it.writeByteArray(16, filter) }
        val message = ProtoNode.encode {
            it.writeByteArray(119693434, parameters)
            it.writeInt32(2, 12)
        }
        return Base64.getUrlEncoder().encodeToString(message)
    }

    @Test fun onlyTopMessagesChangesAndOtherFieldsSurvive() {
        val top = continuation(4)
        val all = continuation(1)
        assertEquals(all, LiveChatFilterMode.allMessages(top))
        assertEquals(all.trimEnd('='), LiveChatFilterMode.allMessages(top.trimEnd('=')))
        assertEquals(all.replace("=", "%3D"), LiveChatFilterMode.allMessages(top.replace("=", "%3D")))
        for (value in listOf("", "??", "AAAA", all, continuation(7))) {
            assertEquals(value, LiveChatFilterMode.allMessages(value))
        }
    }
}
