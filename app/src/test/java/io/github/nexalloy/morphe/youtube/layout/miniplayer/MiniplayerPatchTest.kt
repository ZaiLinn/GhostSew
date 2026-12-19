package io.github.nexalloy.morphe.youtube.layout.miniplayer

import io.github.nexalloy.ApkContext
import io.github.nexalloy.morphe.youtube.YouTubePatches
import io.github.nexalloy.morphe.youtube.misc.settings.SettingsHook
import io.github.nexalloy.morphe.youtube.misc.settings.finalizeYouTubeSettings
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Registry, preference key, and DEX fingerprint coverage for [miniplayerPatch].
 */
class MiniplayerPatchTest {

    @Test
    fun `miniplayer patch is registered, toggleable, and ordered before settings hook and finalization`() {
        assertTrue(miniplayerPatch.isToggleable, "Miniplayer must be toggleable")
        assertSame(miniplayerPatch, YouTubePatches.single { it === miniplayerPatch })
        assertSame(miniplayerPatch, YouTubePatches.single { it.name == "Miniplayer" })

        val patchIndex = YouTubePatches.indexOf(miniplayerPatch)
        val settingsHookIndex = YouTubePatches.indexOf(SettingsHook)
        val finalizeIndex = YouTubePatches.indexOf(finalizeYouTubeSettings)
        assertFalse(settingsHookIndex < 0)
        assertFalse(finalizeIndex < 0)
        assertTrue(patchIndex < settingsHookIndex, "Miniplayer must register before SettingsHook")
        assertTrue(patchIndex < finalizeIndex, "Miniplayer must register before finalizeYouTubeSettings")
    }

    @Test
    fun `miniplayer settings keys match extension declarations and default resources`() {
        val settingsSource = File("../morphe-patches/extensions/youtube/src/main/java/app/morphe/extension/youtube/settings/Settings.java").readText()
        val stringsXml = File("../morphe-patches/patches/src/main/resources/addresources/values/youtube/strings.xml").readText()
        val arraysXml = File("../morphe-patches/patches/src/main/resources/addresources/values/youtube/arrays.xml").readText()

        val settingKeys = listOf(
            "morphe_miniplayer_type",
            "morphe_miniplayer_disable_resuming",
            "morphe_miniplayer_hide_title",
            "morphe_miniplayer_swipe_up_expand",
            "morphe_miniplayer_docked",
            "morphe_miniplayer_glass",
            "morphe_miniplayer_disable_rounded_corners",
            "morphe_miniplayer_hide_overlay_buttons",
            "morphe_miniplayer_width_dip",
            "morphe_miniplayer_opacity",
            "morphe_miniplayer_disable_drag_and_drop",
            "morphe_miniplayer_snap_to_sides",
            "morphe_miniplayer_disable_auto_move_on_scroll",
            "morphe_miniplayer_disable_horizontal_drag",
            "morphe_miniplayer_disable_horizontal_drag_playback",
            "morphe_miniplayer_disable_horizontal_reposition",
        )
        for (key in settingKeys) {
            assertTrue("\"$key\"" in settingsSource, "Missing Settings.java declaration for $key")
            assertTrue("name=\"${key}_title\"" in stringsXml, "Missing string resource ${key}_title")
        }

        val requiredScreensAndCategories = listOf(
            "morphe_miniplayer_screen_title",
            "morphe_miniplayer_dragging_category_title",
            "morphe_miniplayer_not_available_title",
        )
        for (name in requiredScreensAndCategories) {
            assertTrue("name=\"$name\"" in stringsXml, "Missing string resource $name")
        }

        val requiredArrays = listOf(
            "morphe_miniplayer_type_entries",
            "morphe_miniplayer_type_entry_values",
            "morphe_miniplayer_type_21_29_entries",
            "morphe_miniplayer_type_21_29_entry_values",
            "morphe_miniplayer_type_legacy_20_03_entries",
            "morphe_miniplayer_type_legacy_20_03_entry_values",
        )
        for (arrayName in requiredArrays) {
            assertTrue("name=\"$arrayName\"" in arraysXml, "Missing string-array resource $arrayName")
        }
    }

    @Test
    fun `miniplayer fingerprints resolve on youtube 21_45_82`() {
        val apk = File("binaries/com.google.android.youtube_21.45.82.apk")
        assumeTrue(apk.isFile, "Missing ${apk.path}")

        ApkContext(apk.absolutePath).use { ctx ->
            ctx.setupCurrentThread()
            with(ctx.dexkit) {
                val resolved = linkedMapOf(
                    "ShowMiniplayerCommandFingerprint" to ShowMiniplayerCommandFingerprint().descriptor,
                    "showMiniplayerCommandResumeCheckMethod" to showMiniplayerCommandResumeCheckMethod().descriptor,
                    "MiniplayerDragAndDropFingerprint" to MiniplayerDragAndDropFingerprint().descriptor,
                    "MiniplayerRoundedCornersFingerprint" to MiniplayerRoundedCornersFingerprint().descriptor,
                    "MiniplayerRectDragFieldsNameFingerprint" to MiniplayerRectDragFieldsNameFingerprint().descriptor,
                    "miniplayerPreviousRectField" to miniplayerPreviousRectField().descriptor,
                    "MiniplayerAnimatedExpandFingerprint" to MiniplayerAnimatedExpandFingerprint().descriptor,
                    "miniplayerAnimatedExpandCornerField" to miniplayerAnimatedExpandCornerField().descriptor,
                    "miniplayerAnimatedExpandResetMethod" to miniplayerAnimatedExpandResetMethod().descriptor,
                    "MiniplayerHorizontalDragPlaybackFingerprint" to MiniplayerHorizontalDragPlaybackFingerprint().descriptor,
                    "MiniplayerHorizontalDragAnimationEndFingerprint" to MiniplayerHorizontalDragAnimationEndFingerprint().descriptor,
                    "miniplayerHorizontalDragControllerField" to miniplayerHorizontalDragControllerField().descriptor,
                    "miniplayerHorizontalDragUpdateCornerMethod" to miniplayerHorizontalDragUpdateCornerMethod().descriptor,
                    "MiniplayerHorizontalRepositionFingerprint" to MiniplayerHorizontalRepositionFingerprint().descriptor,
                    "MiniplayerOffscreenRectValidatorFingerprint" to MiniplayerOffscreenRectValidatorFingerprint().descriptor,
                    "MiniplayerOffscreenHandlerFingerprint" to MiniplayerOffscreenHandlerFingerprint().descriptor,
                    "miniplayerRectField" to miniplayerRectField().descriptor,
                    "MiniplayerSnapToCornerLegacyFingerprint" to MiniplayerSnapToCornerLegacyFingerprint().descriptor,
                    "miniplayerLegacyCornerRectMethod" to miniplayerLegacyCornerRectMethod().descriptor,
                    "MiniplayerAnimateToFingerprint" to MiniplayerAnimateToFingerprint().descriptor,
                    "miniplayerDestinationRectField" to miniplayerDestinationRectField().descriptor,
                    "miniplayerAnimatorField" to miniplayerAnimatorField().descriptor,
                    "MiniplayerLayoutFingerprint" to MiniplayerLayoutFingerprint().descriptor,
                    "miniplayerLayoutRectMethod" to miniplayerLayoutRectMethod().descriptor,
                    "MiniplayerBottomBarChangeFingerprint" to MiniplayerBottomBarChangeFingerprint().descriptor,
                    "MiniplayerFlingFingerprint" to MiniplayerFlingFingerprint().descriptor,
                    "NextGenWatchLayoutOnInterceptTouchEventFingerprint" to NextGenWatchLayoutOnInterceptTouchEventFingerprint().descriptor,
                    "ListLayoutChangeFingerprint" to ListLayoutChangeFingerprint().descriptor,
                    "listLayoutPendingField" to listLayoutPendingField().descriptor,
                    "listLayoutWidthField" to listLayoutWidthField().descriptor,
                    "listLayoutHeightField" to listLayoutHeightField().descriptor,
                    "MiniplayerModernCloseButtonFingerprint" to MiniplayerModernCloseButtonFingerprint().descriptor,
                    "MiniplayerModernExpandButtonFingerprint" to MiniplayerModernExpandButtonFingerprint().descriptor,
                    "MiniplayerModernActionButtonFingerprint" to MiniplayerModernActionButtonFingerprint().descriptor,
                    "miniplayerModernButtonWrapperViewField" to miniplayerModernButtonWrapperViewField().descriptor,
                    "MiniplayerSetIconsFingerprint" to MiniplayerSetIconsFingerprint().descriptor,
                    "MiniplayerControlsFingerprint" to MiniplayerControlsFingerprint().descriptor,
                    "miniplayerControlsLayoutField" to miniplayerControlsLayoutField().descriptor,
                    "MiniplayerControlsVisibilityFingerprint" to MiniplayerControlsVisibilityFingerprint().descriptor,
                    "MiniplayerContainerMeasureFingerprint" to MiniplayerContainerMeasureFingerprint().descriptor,
                    "MiniplayerContainerVisibilityFingerprint" to MiniplayerContainerVisibilityFingerprint().descriptor,
                    "miniplayerContainerVisibilityHelperMethod" to miniplayerContainerVisibilityHelperMethod().descriptor,
                    "BottomUiContainerReportHeightFingerprint" to BottomUiContainerReportHeightFingerprint().descriptor,
                    "WatchLayoutChildrenOrderFingerprint" to WatchLayoutChildrenOrderFingerprint().descriptor,
                )
                resolved.forEach { (name, desc) ->
                    assertNotNull(desc, "$name failed to resolve")
                    assertTrue(desc.isNotBlank(), "$name resolved blank descriptor")
                }

                val aspectMethods = miniplayerHorizontalRepositionAspectRatioMethods()
                assertTrue(
                    aspectMethods.isNotEmpty(),
                    "Expected at least one aspect-ratio helper method in MiniplayerHorizontalRepositionFingerprint",
                )
            }
        }
    }
}
