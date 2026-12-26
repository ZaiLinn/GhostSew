/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import androidx.annotation.Nullable;

import app.morphe.extension.shared.Utils;

public class VersionCheckPatch {
    public static final boolean is_2026_25_or_greater = isVersionAtLeast(Utils.getAppVersionName(), "2026.25.0");

    public static boolean isVersionAtLeast(@Nullable String actual, @Nullable String target) {
        long[] actualParts = parseVersionSegments(actual);
        long[] targetParts = parseVersionSegments(target);
        if (actualParts == null || targetParts == null) {
            return false;
        }
        int maxLength = Math.max(actualParts.length, targetParts.length);
        for (int i = 0; i < maxLength; i++) {
            long actualSegment = i < actualParts.length ? actualParts[i] : 0L;
            long targetSegment = i < targetParts.length ? targetParts[i] : 0L;
            if (actualSegment != targetSegment) {
                return actualSegment > targetSegment;
            }
        }
        return true;
    }

    @Nullable
    private static long[] parseVersionSegments(@Nullable String version) {
        if (version == null) {
            return null;
        }
        String trimmed = version.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        String[] rawParts = trimmed.split("\\.");
        long[] parsed = new long[rawParts.length];
        for (int i = 0; i < rawParts.length; i++) {
            String part = rawParts[i];
            int end = 0;
            while (end < part.length() && Character.isDigit(part.charAt(end))) {
                end++;
            }
            if (end == 0) {
                if (i == 0) {
                    return null;
                }
                parsed[i] = 0L;
                continue;
            }
            try {
                parsed[i] = Long.parseLong(part.substring(0, end));
            } catch (NumberFormatException ex) {
                if (i == 0) {
                    return null;
                }
                parsed[i] = 0L;
            }
        }
        return parsed;
    }
}
