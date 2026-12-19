package app.morphe.extension.youtube.patches.components;

import java.io.IOException;
import java.util.Base64;

import app.morphe.extension.youtube.patches.utils.ProtoNode;

/** Change only a known Top messages mode in the initial live chat continuation. */
public final class LiveChatFilterMode {
    private static final int LIVE_CHAT_PARAMETERS = 119693434;
    private static final int CHAT_FILTER = 16;
    private static final int MODE = 1;
    private static final long TOP_MESSAGES = 4;
    private static final long ALL_MESSAGES = 1;

    private LiveChatFilterMode() {}

    public static String allMessages(String original) {
        if (original.isEmpty()) return original;
        try {
            String encoded = original.replace("%3D", "=").replace("%3d", "=");
            byte[] bytes = Base64.getUrlDecoder().decode(encoded);
            var message = ProtoNode.parse(bytes);
            if (message == null) return original;
            var mode = ProtoNode.field(ProtoNode.message(message, LIVE_CHAT_PARAMETERS, CHAT_FILTER), MODE);
            if (mode == null || !Long.valueOf(TOP_MESSAGES).equals(mode.getVarint())) return original;
            mode.setVarint(ALL_MESSAGES);
            byte[] changed = ProtoNode.write(message);
            if (changed.length != bytes.length) return original;
            var encoder = Base64.getUrlEncoder();
            if (!encoded.endsWith("=")) encoder = encoder.withoutPadding();
            String result = encoder.encodeToString(changed);
            if (original.endsWith("%3D")) return result.replace("=", "%3D");
            if (original.endsWith("%3d")) return result.replace("=", "%3d");
            return result;
        } catch (IOException | RuntimeException ignored) {
            return original;
        }
    }
}
