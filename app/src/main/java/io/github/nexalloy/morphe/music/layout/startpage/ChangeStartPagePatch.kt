package io.github.nexalloy.morphe.music.layout.startpage

import app.morphe.extension.music.patches.ChangeStartPagePatch
import io.github.nexalloy.hookMethod
import io.github.nexalloy.morphe.music.misc.settings.PreferenceScreen
import io.github.nexalloy.morphe.shared.misc.settings.preference.ListPreference
import io.github.nexalloy.morphe.shared.misc.settings.preference.noTitleUnsortedPreferenceCategory
import io.github.nexalloy.patch

val changeStartPagePatch = patch(
    name = "Change start page",
    description = "Adds an option to set which page the app opens in instead of the homepage.",
) {
    PreferenceScreen.GENERAL.addPreferences(
        noTitleUnsortedPreferenceCategory(
            ListPreference(
                key = "morphe_change_start_page",
                entriesKey = "morphe_music_start_page_entries",
                entryValuesKey = "morphe_music_start_page_entry_values"
            )
        )
    )

    // Upstream transforms the browse id field read or the returned browse id of the cold
    // start method. At runtime the same is achieved by transforming the returned value.
    ColdStartUpFingerprint.hookMethod {
        after {
            it.result = ChangeStartPagePatch.overrideBrowseId(it.result as String?)
        }
    }
}
