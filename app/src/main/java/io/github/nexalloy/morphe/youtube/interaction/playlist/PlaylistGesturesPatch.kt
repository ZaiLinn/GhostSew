package io.github.nexalloy.morphe.youtube.interaction.playlist

import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import app.morphe.extension.youtube.patches.PlaylistPatch
import io.github.nexalloy.morphe.ResourceType
import io.github.nexalloy.morphe.getResourceId
import io.github.nexalloy.morphe.shared.misc.settings.preference.SwitchPreference
import io.github.nexalloy.morphe.youtube.interaction.copytext.ComponentHostDispatchTouchEventFingerprint
import io.github.nexalloy.morphe.youtube.misc.feedcards.FeedCardComponentHostLayoutFingerprint
import io.github.nexalloy.morphe.youtube.misc.litho.rendernext.hookRenderNextLayout
import io.github.nexalloy.morphe.youtube.misc.litho.rendernext.hookRenderNextTouch
import io.github.nexalloy.morphe.youtube.misc.litho.rendernext.installRenderNext
import io.github.nexalloy.morphe.youtube.misc.litho.rendernext.renderNextSupportPatch
import io.github.nexalloy.morphe.youtube.misc.navigation.addBrowseIdHook
import io.github.nexalloy.morphe.youtube.misc.navigation.addSearchResultsHook
import io.github.nexalloy.morphe.youtube.misc.navigation.browseIdHookPatch
import io.github.nexalloy.morphe.youtube.misc.playertype.PlayerTypeHook
import io.github.nexalloy.morphe.youtube.misc.settings.PreferenceScreen
import io.github.nexalloy.morphe.youtube.misc.settings.SettingsHook
import io.github.nexalloy.patch
import io.github.nexalloy.scopedHook

internal val playlistGesturesPatch = patch(
    name = "Playlist drag handles",
    description = "Widens drag handles and enables long press to reorder editable playlist rows.",
) {
    dependsOn(SettingsHook, PlayerTypeHook, browseIdHookPatch, renderNextSupportPatch)
    PreferenceScreen.FEED.addPreferences(
        SwitchPreference("morphe_playlist_wide_drag_handles", summary = true),
        SwitchPreference("morphe_playlist_long_press_drag", summary = true),
    )
    addBrowseIdHook(PlaylistPatch::setBrowseId)
    addSearchResultsHook(PlaylistPatch::clearBrowseId)

    installRenderNext("playlist gestures") {
        hookRenderNextLayout(PlaylistPatch::onComponentHostLayout)
        hookRenderNextTouch(PlaylistPatch::onComponentHostTouch)
    }
    FeedCardComponentHostLayoutFingerprint.hookMethod {
        after {
            if (!it.hasThrowable()) PlaylistPatch.onComponentHostLayout(it.thisObject as ViewGroup)
        }
    }
    ComponentHostDispatchTouchEventFingerprint.hookMethod {
        before {
            if (PlaylistPatch.onComponentHostTouch(it.thisObject as ViewGroup, it.args[0] as MotionEvent)) {
                it.result = true
            }
        }
    }

    val handleId = getResourceId(ResourceType.ID, "drag_handle")
    val findViewById = View::class.java.getMethod("findViewById", Int::class.javaPrimitiveType)
    ::playlistRowBindMethods.dexMethodList.forEach { method ->
        method.hookMethod(scopedHook(findViewById) {
            after {
                if (innerDepth == 0 && it.args[0] == handleId && !it.hasThrowable()) {
                    (it.result as? View)?.let(PlaylistPatch::onDragHandleCreated)
                }
            }
        })
    }
}
