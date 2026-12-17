/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import androidx.annotation.Nullable;

import app.morphe.extension.music.settings.Settings;

public final class ChangeStartPagePatch {
    public enum StartPage {
        DEFAULT, HOME, LIBRARY
    }

    @Nullable
    public static String overrideBrowseId(@Nullable String original) {
        if (original == null || "FEmusic_library_sideloaded_tracks".equals(original)) {
            // Accounts without a home feed need the local tracks fallback.
            return original;
        }
        return switch (Settings.CHANGE_START_PAGE.get()) {
            case DEFAULT -> original;
            case HOME -> "FEmusic_home";
            case LIBRARY -> "FEmusic_library_landing";
        };
    }
}
