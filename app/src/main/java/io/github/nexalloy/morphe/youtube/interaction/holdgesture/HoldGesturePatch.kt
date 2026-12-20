package io.github.nexalloy.morphe.youtube.interaction.holdgesture

import android.view.ViewGroup
import app.morphe.extension.shared.ResourceUtils
import app.morphe.extension.youtube.holdgesture.HoldGestureController
import app.morphe.extension.youtube.settings.preference.HoldGestureLauncherActionPreference
import app.morphe.extension.youtube.settings.preference.HoldGestureSwitchPreference
import io.github.nexalloy.morphe.shared.misc.settings.preference.InputType
import io.github.nexalloy.morphe.shared.misc.settings.preference.ListPreference
import io.github.nexalloy.morphe.shared.misc.settings.preference.PreferenceCategory
import io.github.nexalloy.morphe.shared.misc.settings.preference.PreferenceScreenPreference
import io.github.nexalloy.morphe.shared.misc.settings.preference.PreferenceScreenPreference.Sorting
import io.github.nexalloy.morphe.shared.misc.settings.preference.SwitchPreference
import io.github.nexalloy.morphe.shared.misc.settings.preference.TextPreference
import io.github.nexalloy.morphe.youtube.layout.sponsorblock.controlsOverlayFingerprint
import io.github.nexalloy.morphe.youtube.misc.settings.PreferenceScreen
import io.github.nexalloy.morphe.youtube.video.speed.custom.TapAndHoldSpeedFingerprint
import io.github.nexalloy.patch
import io.github.nexalloy.scopedHook
import org.luckypray.dexkit.wrap.DexMethod

/**
 * Turns YouTube's tap-and-hold for 2x playback into a drag gesture: sideways drag changes the
 * speed, a downward drag locks it, and an upward drag opens a launcher of actions.
 *
 * Runtime translation of upstream `HoldGesturePatch`:
 * - the tap-and-hold speed runnable is handed over to [HoldGestureController.onTapAndHold] so the
 *   controller takes over the press; when it accepts the gesture the original speed-up runnable
 *   is skipped;
 * - the player overlay container is handed to [HoldGestureController.initialize] so the
 *   controller can attach its own overlay views.
 *
 * The controller itself guards every entry point on the `morphe_hold_gesture` setting and on
 * Shorts / press-to-swipe state, so the hooks install unconditionally.
 */
val HoldGesturePatch = patch(
    name = "Hold gesture",
    description = "Adds a drag gesture to hold the video: change the speed, lock it, or run actions.",
) {
    PreferenceScreen.PLAYER.addPreferences(holdGestureScreen())

    // Hand the tap-and-hold press over to the controller. When it accepts the gesture, the host
    // runnable's own 2x speed-up is skipped.
    TapAndHoldSpeedFingerprint.hookMethod {
        before {
            if (HoldGestureController.onTapAndHold()) {
                it.result = Unit
            }
        }
    }

    // Attach the controller's overlay views to the player overlay container, the same layout
    // the SponsorBlock overlay is added to.
    val controlsOverlayLayout = ResourceUtils.getLayoutIdentifier(
        "size_adjustable_youtube_controls_overlay"
    )
    ::controlsOverlayFingerprint.hookMethod(
        scopedHook(
            DexMethod(
                "Landroid/view/LayoutInflater;->inflate(ILandroid/view/ViewGroup;)Landroid/view/View;"
            ).toMember(),
        ) {
            after { param ->
                if (param.args[0] != controlsOverlayLayout) return@after
                val overlayView = param.result as? ViewGroup ?: return@after
                HoldGestureController.initialize(overlayView)
            }
        },
    )
}

private fun launcherSlotPreference(slot: Int): ListPreference = ListPreference(
    key = "morphe_hold_gesture_launcher_slot_$slot",
    tag = HoldGestureLauncherActionPreference::class.java,
    entriesKey = "morphe_hold_gesture_launcher_action_entries",
    entryValuesKey = "morphe_hold_gesture_launcher_action_entry_values",
)

internal fun holdGestureScreen() =
    PreferenceScreenPreference(
        key = "morphe_hold_gesture_screen",
        sorting = Sorting.UNSORTED,
        preferences = setOf(
            SwitchPreference(
                key = "morphe_hold_gesture",
                tag = HoldGestureSwitchPreference::class.java,
            ),
            SwitchPreference("morphe_hold_gesture_haptic_feedback"),
            PreferenceCategory(
                key = "morphe_hold_gesture_speed_category",
                sorting = Sorting.UNSORTED,
                titleKey = "morphe_swipe_zone_label_speed",
                preferences = setOf(
                    SwitchPreference("morphe_hold_gesture_speed_swipe"),
                    ListPreference("morphe_hold_gesture_speed_step"),
                    ListPreference("morphe_hold_gesture_speed_sensitivity"),
                    TextPreference(
                        "morphe_hold_gesture_speed_min",
                        inputType = InputType.NUMBER_DECIMAL,
                    ),
                    TextPreference(
                        "morphe_hold_gesture_speed_max",
                        inputType = InputType.NUMBER_DECIMAL,
                    ),
                ),
            ),
            PreferenceCategory(
                key = "morphe_hold_gesture_lock_category",
                sorting = Sorting.UNSORTED,
                preferences = setOf(
                    SwitchPreference("morphe_hold_gesture_lock"),
                    SwitchPreference("morphe_hold_gesture_lock_badge_always"),
                    SwitchPreference("morphe_hold_gesture_unlock_on_video_change"),
                ),
            ),
            PreferenceCategory(
                key = "morphe_hold_gesture_launcher_category",
                sorting = Sorting.UNSORTED,
                preferences = setOf(
                    SwitchPreference("morphe_hold_gesture_launcher"),
                    ListPreference(
                        key = "morphe_hold_gesture_launcher_slot_count",
                        entriesKey = "morphe_hold_gesture_launcher_slot_count_entries",
                        entryValuesKey = "morphe_hold_gesture_launcher_slot_count_entry_values",
                    ),
                    launcherSlotPreference(1),
                    launcherSlotPreference(2),
                    launcherSlotPreference(3),
                    launcherSlotPreference(4),
                    launcherSlotPreference(5),
                ),
            ),
        ),
    )
