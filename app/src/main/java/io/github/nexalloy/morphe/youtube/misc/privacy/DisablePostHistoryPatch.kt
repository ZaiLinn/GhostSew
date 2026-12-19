package io.github.nexalloy.morphe.youtube.misc.privacy

import app.morphe.extension.youtube.patches.DisablePostHistoryPatch
import io.github.nexalloy.morphe.shared.misc.request.buildRequestPatch
import io.github.nexalloy.morphe.shared.misc.request.hookBuildRequest
import io.github.nexalloy.morphe.shared.misc.settings.preference.SwitchPreference
import io.github.nexalloy.morphe.youtube.misc.settings.PreferenceScreen
import io.github.nexalloy.patch

val DisablePostHistory = patch(
    name = "Disable post history",
    description = "Adds an option to stop community posts you open or scroll past from being added to your YouTube history."
) {
    dependsOn(buildRequestPatch)

    PreferenceScreen.MISC.addPreferences(
        SwitchPreference("morphe_disable_post_history", summary = true)
    )

    hookBuildRequest { url, headers ->
        @Suppress("UNCHECKED_CAST")
        DisablePostHistoryPatch.removeAccountFromLogEvents(url, headers) as MutableMap<String, String>?
    }
}
