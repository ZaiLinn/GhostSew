package io.github.nexalloy.morphe.youtube.interaction.playlistsearch

import android.app.Dialog
import android.view.View
import app.morphe.extension.youtube.patches.PlaylistSearchPatch
import app.morphe.extension.youtube.patches.SaveToPlaylistSearchPatch
import app.morphe.extension.youtube.patches.components.SaveToPlaylistFilter
import de.robv.android.xposed.XposedHelpers
import io.github.nexalloy.morphe.shared.misc.litho.filter.addLithoFilter
import io.github.nexalloy.morphe.shared.misc.litho.relayout.LithoViewOnMeasureFingerprint
import io.github.nexalloy.morphe.shared.misc.settings.preference.SwitchPreference
import io.github.nexalloy.morphe.youtube.layout.flyout.FeedBottomSheetFlyoutFingerprint
import io.github.nexalloy.morphe.youtube.misc.navigation.addBrowseIdHook
import io.github.nexalloy.morphe.youtube.misc.navigation.addSearchResultsHook
import io.github.nexalloy.morphe.youtube.misc.navigation.browseIdHookPatch
import io.github.nexalloy.morphe.youtube.misc.settings.PreferenceScreen
import io.github.nexalloy.morphe.youtube.misc.toolbar.actionBarMenuHookPatch
import io.github.nexalloy.morphe.youtube.misc.toolbar.addActionBarMenuHook
import io.github.nexalloy.patch

val playlistSearchPatch = patch(
    name = "Playlist search",
    description = "Adds a button to playlist pages to search the videos of that playlist, " +
        "and a search field to the Save to playlist menu to find a playlist by its name.",
) {
    dependsOn(browseIdHookPatch, actionBarMenuHookPatch)

    PreferenceScreen.GENERAL.addPreferences(
        SwitchPreference("morphe_playlist_search", summary = true),
        SwitchPreference("morphe_save_to_playlist_search", summary = true),
    )

    // A playlist page browses by its playlist id, which is what the search is scoped to.
    addBrowseIdHook(PlaylistSearchPatch::setBrowseId)

    // Leaving a playlist for the search feed shows no browse page, so nothing would
    // otherwise replace the browse id of the playlist.
    addSearchResultsHook(PlaylistSearchPatch::clearBrowseId)

    // A playlist page shows its search in an action bar of its own, not in the toolbar of the app.
    addActionBarMenuHook(PlaylistSearchPatch::addSearchMenuItem)

    // region Save to playlist search.

    // The Save to playlist menu is a bottom sheet, and the search field is added above its list.
    FeedBottomSheetFlyoutFingerprint.hookMethod {
        after {
            SaveToPlaylistSearchPatch.onBottomSheetCreated(it.result as? Dialog)
        }
    }

    // The names of the playlists are found in the Litho elements of their rows.
    addLithoFilter(SaveToPlaylistFilter())

    // The rows of the list measure themselves with the size of their elements, so the rows
    // that the search filters out are measured with no height here.
    LithoViewOnMeasureFingerprint.hookMethod {
        after {
            if (it.hasThrowable()) return@after
            val view = it.thisObject as? View ?: return@after
            if (SaveToPlaylistSearchPatch.isRowHidden(view)) {
                val widthSpec = it.args.firstOrNull() as? Int ?: return@after
                runCatching {
                    XposedHelpers.callMethod(
                        view, "setMeasuredDimension",
                        View.MeasureSpec.getSize(widthSpec), 0
                    )
                }
            }
        }
    }

    // endregion
}
