/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6375
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */
package app.morphe.extension.youtube.patches.components;

import java.util.List;

import app.morphe.extension.shared.patches.ElementHostsPatch;
import app.morphe.extension.shared.patches.components.ContextInterface;
import app.morphe.extension.youtube.patches.utils.ProtoNode;

/** Select the whole item before requesting its buffer. Nested Litho nodes can share icon tables. */
final class LayoutElementMatcher {
    private static final String FIRST_CONTAINER = "|CellType|ContainerType|";
    static final String MEMBER_ICON = "yt_fill_experimental_star_circle";
    static final String LEGACY_MEMBER_ICON = "yt_fill_memberships_black";
    static final int BADGE_ICON_FIELD = 7;

    private LayoutElementMatcher() {}

    static boolean isClassicMix(String element) {
        return element.contains("video_lockup_with_attachment.e")
                && (element.contains("?list=RD") || element.contains("&list=RD"))
                && !element.contains("cell_description_body") && !element.contains("channel_profile");
    }

    static boolean needsPostChildren(ContextInterface context, boolean postPage, boolean hidePreview, boolean hideDislike) {
        return (hidePreview || hideDislike) && !postPage && ElementHostsPatch.isRenderNextContext(context);
    }

    private static boolean isMemberIcon(ProtoNode node) {
        if (node.getFieldNumber() != BADGE_ICON_FIELD || !node.isText()) return false;
        String icon = node.getText();
        return icon.startsWith(MEMBER_ICON) || icon.startsWith(LEGACY_MEMBER_ICON);
    }

    static boolean accepts(ContextInterface context, String identifier, CharSequence path, boolean firstContainer) {
        if (ElementHostsPatch.isRenderNextContext(context)) {
            return path.length() == identifier.length() + 1 && path.charAt(identifier.length()) == '|';
        }
        if (firstContainer && path.length() != identifier.length() + FIRST_CONTAINER.length()) return false;
        String suffix = firstContainer ? FIRST_CONTAINER : "|CellType|";
        int start = path.length() - suffix.length();
        if (start < 0) return false;
        for (int i = 0; i < suffix.length(); i++) {
            if (path.charAt(start + i) != suffix.charAt(i)) return false;
        }
        return true;
    }

    // Offline items include all template icons. Only a badge's icon field counts.
    static boolean hasMembersOnlyBadge(byte[] buffer) {
        List<ProtoNode> element = ProtoNode.parse(buffer);
        if (element == null) return false;
        for (ProtoNode node : ProtoNode.textNodes(element)) {
            if (isMemberIcon(node)) return true;
            // Tag 7 is ':' and a length of 32+ is also printable. ProtoNode can classify
            // a message containing only this field as UTF-8. Validate the nested wire format.
            String text = node.getText();
            if (text.startsWith(":") && (text.startsWith(MEMBER_ICON, 2) || text.startsWith(LEGACY_MEMBER_ICON, 2))) {
                List<ProtoNode> nested = ProtoNode.parse(node.getPayload());
                if (nested != null && nested.size() == 1 && isMemberIcon(nested.get(0))) return true;
            }
        }
        return false;
    }
}
