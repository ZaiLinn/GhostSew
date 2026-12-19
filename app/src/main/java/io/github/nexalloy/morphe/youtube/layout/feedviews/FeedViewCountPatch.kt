package io.github.nexalloy.morphe.youtube.layout.feedviews

import app.morphe.extension.youtube.patches.FeedViewCountPatch
import io.github.nexalloy.morphe.setExtensionIsPatchIncluded
import io.github.nexalloy.morphe.shared.misc.textcomponent.hookLithoSpannableString
import io.github.nexalloy.morphe.shared.misc.textcomponent.lithoSpannableStringPatch
import io.github.nexalloy.morphe.youtube.layout.hide.general.HideLayoutComponents
import io.github.nexalloy.morphe.youtube.misc.feedcards.feedVideoCardsHookPatch
import io.github.nexalloy.morphe.youtube.misc.litho.rendernext.hookRenderNextSpannableString
import io.github.nexalloy.morphe.youtube.misc.litho.rendernext.installRenderNext
import io.github.nexalloy.morphe.youtube.misc.litho.rendernext.renderNextSupportPatch
import io.github.nexalloy.morphe.shared.misc.settings.preference.SwitchPreference
import io.github.nexalloy.morphe.youtube.misc.settings.PreferenceScreen
import io.github.nexalloy.patch

internal val feedViewCountPatch = patch(
    name = "Feed view count",
    description = "Adds the view count to the bottom left of the thumbnails of feed videos."
) {
    dependsOn(
        feedVideoCardsHookPatch,
        HideLayoutComponents,
        lithoSpannableStringPatch,
        renderNextSupportPatch,
    )

    PreferenceScreen.FEED.addPreferences(
        SwitchPreference("morphe_feed_view_count", summary = true)
    )

    setExtensionIsPatchIncluded(FeedViewCountPatch::class.java)

    // Litho cards: keep the parsed view count on the subtitle text while the badge is drawn.
    hookLithoSpannableString(FeedViewCountPatch::onLithoTextLoaded)

    // RenderNext creates the subtitle text without the feed subtitle hook, so it is handled here too.
    installRenderNext("feed view count") {
        hookRenderNextSpannableString(FeedViewCountPatch::onLithoTextLoaded)
    }
}
