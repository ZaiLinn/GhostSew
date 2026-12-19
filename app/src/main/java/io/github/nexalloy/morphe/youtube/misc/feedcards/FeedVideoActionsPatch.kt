package io.github.nexalloy.morphe.youtube.misc.feedcards

import app.morphe.extension.youtube.patches.FeedThumbnailScrubPatch
import io.github.nexalloy.morphe.youtube.misc.loadvideo.loadVideoHookPatch
import android.view.MotionEvent
import android.view.ViewGroup
import app.morphe.extension.youtube.patches.FeedVideoActionsPatch
import app.morphe.extension.youtube.settings.Settings
import io.github.nexalloy.morphe.setExtensionIsPatchIncluded
import io.github.nexalloy.morphe.shared.misc.settings.preference.SwitchPreference
import io.github.nexalloy.morphe.youtube.interaction.copytext.ComponentHostDispatchTouchEventFingerprint
import io.github.nexalloy.morphe.youtube.layout.flyout.flyoutPatch
import io.github.nexalloy.morphe.youtube.misc.auth.authHookPatch
import io.github.nexalloy.morphe.youtube.misc.commandrouter.commandRouterHookPatch
import io.github.nexalloy.morphe.youtube.misc.litho.rendernext.hookRenderNextTouch
import io.github.nexalloy.morphe.youtube.misc.litho.rendernext.installRenderNext
import io.github.nexalloy.morphe.youtube.misc.settings.PreferenceScreen
import io.github.nexalloy.patch

internal val feedVideoActionsPatch = patch(
    name = "Feed video actions",
    description = "Adds thumbnail scrubbing, a long press menu and a Watch later button to video cards.",
) {
    PreferenceScreen.FEED.addPreferences(
        SwitchPreference("morphe_feed_thumbnail_scrub", summary = true),
        SwitchPreference("morphe_feed_thumbnail_scrub_open_on_release", summary = true),
        SwitchPreference("morphe_feed_long_press_menu", summary = true),
        SwitchPreference("morphe_feed_watch_later_button", summary = true),
    )
    if (Settings.FEED_THUMBNAIL_SCRUB.get()) {
        dependsOn(loadVideoHookPatch)
        setExtensionIsPatchIncluded(FeedThumbnailScrubPatch::class.java)
    } else if (!Settings.FEED_LONG_PRESS_MENU.get() && !Settings.FEED_WATCH_LATER_BUTTON.get()) return@patch
    dependsOn(feedVideoCardsHookPatch, flyoutPatch)
    if (Settings.FEED_WATCH_LATER_BUTTON.get()) {
        dependsOn(authHookPatch, commandRouterHookPatch)
    }
    setExtensionIsPatchIncluded(FeedVideoActionsPatch::class.java)
    ComponentHostDispatchTouchEventFingerprint.hookMethod {
        before {
            if (FeedVideoActionsPatch.onComponentHostTouch(it.thisObject as ViewGroup, it.args[0] as MotionEvent)) {
                it.result = true
            }
        }
    }
    installRenderNext("feed actions") { hookRenderNextTouch(FeedVideoActionsPatch::onComponentHostTouch) }
}
