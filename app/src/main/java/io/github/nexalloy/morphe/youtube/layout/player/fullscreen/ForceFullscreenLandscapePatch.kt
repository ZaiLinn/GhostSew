/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/2431
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 *
 * Runtime port of the Morphe patcher patch of the same name
 * (morphe-patches/patches/src/main/kotlin/app/morphe/patches/youtube/layout/player/fullscreen/ForceFullscreenLandscapePatch.kt).
 */

package io.github.nexalloy.morphe.youtube.layout.player.fullscreen

import app.morphe.extension.youtube.patches.ForceFullscreenLandscapePatch
import io.github.nexalloy.morphe.shared.misc.settings.preference.SwitchPreference
import io.github.nexalloy.morphe.youtube.misc.playertype.PlayerTypeFingerprint
import io.github.nexalloy.morphe.youtube.misc.playertype.PlayerTypeHook
import io.github.nexalloy.morphe.youtube.misc.settings.PreferenceScreen
import io.github.nexalloy.patch

val forceFullscreenLandscapePatch = patch(
    name = "Force fullscreen landscape",
    description = "Adds an option to rotate the player to landscape when entering fullscreen mode " +
        "on tablets and other large screen devices.",
) {
    dependsOn(PlayerTypeHook)

    PreferenceScreen.PLAYER.addPreferences(
        SwitchPreference("morphe_force_fullscreen_landscape", summary = true),
    )

    // Called with the player type enum, the same entry point the upstream patcher inserts at
    // the start of the player type setter.
    PlayerTypeFingerprint.hookMethod {
        before { param ->
            val playerType = param.args.firstOrNull() as? Enum<*> ?: return@before
            ForceFullscreenLandscapePatch.onPlayerTypeChanged(playerType)
        }
    }
}
