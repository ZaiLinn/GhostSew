/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5096
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.patches;

import androidx.annotation.Nullable;

/**
 * The element converter parses each element to check if it is rendered with RenderNext,
 * and the converted element then parses the element again. The bytes hooked for the check
 * are used again by the converted element, so the element hooks run once for each element.
 */
@SuppressWarnings("unused")
public final class ElementProtoParserPatch {

    // Different converters can interleave. Never let a background check evict a
    // pending UI-thread conversion. Keep only the next identity match per thread.
    private static final ThreadLocal<HookedElement> current = ThreadLocal.withInitial(HookedElement::new);

    private static final class HookedElement {
        boolean checking;
        byte[] bytes;
        byte[] hookedBytes;
    }

    public static void onRenderNextCheck() {
        HookedElement slot = current.get();
        slot.bytes = null;
        slot.hookedBytes = null;
        slot.checking = true;
    }

    @Nullable
    public static byte[] getHookedElement(byte[] bytes) {
        HookedElement slot = current.get();
        byte[] result = slot.bytes == bytes ? slot.hookedBytes : null;
        slot.bytes = null;
        slot.hookedBytes = null;
        return result;
    }

    /**
     * Removes the bytes of the element that is checked now, so the element hooked again by the converted element
     * is empty, as an element that an element hook hides. Its item is then removed from its list.
     *
     * @param hookedBytes The hooked bytes of the element, which the RenderNext check reads.
     * @return If the element is hidden. Not hidden if it is not checked by the element converter,
     *         such as an element that is not in a list.
     */
    public static boolean hideCheckedElement(byte[] hookedBytes) {
        HookedElement slot = current.get();
        if (slot.bytes == null || slot.hookedBytes != hookedBytes) {
            return false;
        }
        slot.hookedBytes = new byte[0];
        return true;
    }

    public static void setHookedElement(byte[] bytes, byte[] hookedBytes) {
        HookedElement slot = current.get();
        if (!slot.checking) return;
        slot.checking = false;
        slot.bytes = bytes;
        slot.hookedBytes = hookedBytes;
    }
}
