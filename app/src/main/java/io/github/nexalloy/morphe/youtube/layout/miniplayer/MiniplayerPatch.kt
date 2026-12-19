/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 *
 * Runtime port of the Morphe patcher patch of the same name
 * (morphe-patches/patches/src/main/kotlin/app/morphe/patches/youtube/layout/miniplayer/MiniplayerPatch.kt).
 */

@file:Suppress("SpellCheckingInspection")

package io.github.nexalloy.morphe.youtube.layout.miniplayer

import android.animation.ValueAnimator
import android.graphics.Canvas
import android.graphics.Rect
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import app.morphe.extension.shared.settings.preference.SeekBarPreference
import app.morphe.extension.youtube.patches.MinimalMiniplayerPatch
import app.morphe.extension.youtube.patches.MiniplayerPatch
import io.github.nexalloy.morphe.shared.misc.settings.preference.BasePreference
import io.github.nexalloy.morphe.shared.misc.settings.preference.InputType
import io.github.nexalloy.morphe.shared.misc.settings.preference.ListPreference
import io.github.nexalloy.morphe.shared.misc.settings.preference.NonInteractivePreference
import io.github.nexalloy.morphe.shared.misc.settings.preference.PreferenceCategory
import io.github.nexalloy.morphe.shared.misc.settings.preference.PreferenceScreenPreference
import io.github.nexalloy.morphe.shared.misc.settings.preference.SwitchPreference
import io.github.nexalloy.morphe.shared.misc.settings.preference.TextPreference
import io.github.nexalloy.morphe.youtube.insertLiteralOverride
import io.github.nexalloy.morphe.youtube.layout.sponsorblock.seekbarOnDrawFingerprint
import io.github.nexalloy.morphe.youtube.misc.playertype.PlayerTypeHook
import io.github.nexalloy.morphe.youtube.misc.playservice.VersionCheck
import io.github.nexalloy.morphe.youtube.misc.playservice.is_20_37_or_greater
import io.github.nexalloy.morphe.youtube.misc.playservice.is_21_17_or_greater
import io.github.nexalloy.morphe.youtube.misc.playservice.is_21_29_or_greater
import io.github.nexalloy.morphe.youtube.misc.playservice.is_21_30_or_greater
import io.github.nexalloy.morphe.youtube.misc.playservice.is_21_31_or_greater
import io.github.nexalloy.morphe.youtube.misc.playservice.is_21_32_or_greater
import io.github.nexalloy.morphe.youtube.misc.playservice.is_21_39_or_greater
import io.github.nexalloy.morphe.youtube.misc.playservice.is_21_43_or_greater
import io.github.nexalloy.morphe.youtube.misc.playservice.is_21_44_or_greater
import io.github.nexalloy.morphe.youtube.misc.playservice.is_21_45_or_greater
import io.github.nexalloy.morphe.youtube.misc.playservice.is_21_46_or_greater
import io.github.nexalloy.morphe.youtube.misc.settings.PreferenceScreen
import io.github.nexalloy.morphe.youtube.shared.openVideoIntentPatch
import io.github.nexalloy.morphe.youtube.shared.startVideoInformerPatch
import io.github.nexalloy.morphe.youtube.video.format.hookAdaptiveFormat
import io.github.nexalloy.morphe.youtube.video.format.videoFormatPatch
import io.github.nexalloy.morphe.youtube.video.information.VideoInformationPatch
import io.github.nexalloy.hookMethod
import io.github.nexalloy.patch
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.util.Collections
import java.util.WeakHashMap

private const val CORNER_MODE_NONE = 0
private const val CORNER_MODE_SNAP = 1
private const val CORNER_MODE_LAYOUT = 2
private const val CORNER_MODE_BOTTOM_BAR = 3

private class CornerControllerProxy(
    private val controller: Any,
    private val rectField: Field,
    private val destinationField: Field,
    private val animatorField: Field,
    private val cornerRectMethod: Method,
    private val cornerValues: Array<*>,
) : MiniplayerPatch.MiniplayerCornerController {
    override fun patch_getMiniplayerRect(): Rect =
        rectField.get(controller) as Rect

    override fun patch_getMiniplayerDestinationRect(): Rect {
        val animator = animatorField.get(controller) as? ValueAnimator
        return if (animator != null && animator.isRunning) {
            destinationField.get(controller) as Rect
        } else {
            rectField.get(controller) as Rect
        }
    }

    override fun patch_getCornerRect(corner: Int): Rect =
        cornerRectMethod.invoke(controller, cornerValues[corner]) as Rect
}

private class BoundsControllerProxy(
    private val controller: Any,
    private val repositionMethod: Method,
) : MinimalMiniplayerPatch.MiniplayerBoundsController {
    override fun patch_setBounds(bounds: Rect) {
        repositionMethod.invoke(controller, bounds)
    }
}

val miniplayerPatch = patch(
    name = "Miniplayer",
    description = "Adds options to change the in-app minimized player. " +
        "Patching 21.28.208 and lower has more miniplayer types to choose from.",
) {
    dependsOn(
        VersionCheck,
        PlayerTypeHook,
        startVideoInformerPatch,
        videoFormatPatch,
        openVideoIntentPatch,
        VideoInformationPatch,
    )

    val preferences = mutableSetOf<BasePreference>()

    val (typeEntriesKey, typeEntryValuesKey) = when {
        !is_20_37_or_greater ->
            "morphe_miniplayer_type_legacy_20_03_entries" to "morphe_miniplayer_type_legacy_20_03_entry_values"
        is_21_29_or_greater ->
            "morphe_miniplayer_type_21_29_entries" to "morphe_miniplayer_type_21_29_entry_values"
        else ->
            "morphe_miniplayer_type_entries" to "morphe_miniplayer_type_entry_values"
    }
    preferences += ListPreference(
        key = "morphe_miniplayer_type",
        entriesKey = typeEntriesKey,
        entryValuesKey = typeEntryValuesKey,
    )
    if (is_21_29_or_greater && !is_21_31_or_greater) {
        preferences += NonInteractivePreference(
            key = "morphe_miniplayer_not_available",
            selectable = false,
        )
    }

    preferences += SwitchPreference("morphe_miniplayer_disable_resuming", summary = true)
    preferences += SwitchPreference("morphe_miniplayer_hide_title")
    preferences += SwitchPreference("morphe_miniplayer_swipe_up_expand", summary = true)
    preferences += SwitchPreference("morphe_miniplayer_docked", summary = true)
    preferences += SwitchPreference("morphe_miniplayer_glass", summary = true)
    preferences += SwitchPreference("morphe_miniplayer_disable_rounded_corners")
    if (!is_21_29_or_greater) {
        preferences += SwitchPreference("morphe_miniplayer_hide_overlay_buttons")
    }
    if (!is_21_32_or_greater) {
        preferences += TextPreference("morphe_miniplayer_width_dip", inputType = InputType.NUMBER)
    }
    if (!is_21_29_or_greater) {
        preferences += NonInteractivePreference(
            key = "morphe_miniplayer_opacity",
            summaryKey = "morphe_opacity_summary",
            tag = SeekBarPreference::class.java,
        )
    }
    preferences += PreferenceCategory(
        key = "morphe_miniplayer_dragging_category",
        sorting = PreferenceScreenPreference.Sorting.UNSORTED,
        preferences = setOf(
            SwitchPreference("morphe_miniplayer_disable_drag_and_drop", summary = true),
            SwitchPreference("morphe_miniplayer_snap_to_sides", summary = true),
            SwitchPreference("morphe_miniplayer_disable_auto_move_on_scroll", summary = true),
            SwitchPreference("morphe_miniplayer_disable_horizontal_drag", summary = true),
            SwitchPreference("morphe_miniplayer_disable_horizontal_drag_playback", summary = true),
            SwitchPreference("morphe_miniplayer_disable_horizontal_reposition", summary = true),
        ),
    )

    PreferenceScreen.PLAYER.addPreferences(
        PreferenceScreenPreference(
            key = "morphe_miniplayer_screen",
            sorting = PreferenceScreenPreference.Sorting.UNSORTED,
            preferences = preferences,
        ),
    )

    // Core feature flag overrides (handled via FeatureOverride).
    insertLiteralOverride(MINIPLAYER_MODERN_FEATURE_KEY, MiniplayerPatch::getModernFeatureFlagsActiveOverride)
    insertLiteralOverride(MINIPLAYER_DISABLED_FEATURE_KEY, MiniplayerPatch::getMiniplayerOnCloseHandler)
    insertLiteralOverride(MINIPLAYER_DISABLED_SEARCH_FEATURE_KEY, MiniplayerPatch::getMiniplayerOnCloseHandler)

    if (!is_21_29_or_greater) {
        insertLiteralOverride(MINIPLAYER_MODERN_FEATURE_LEGACY_KEY, MiniplayerPatch::getModernMiniplayerOverride)
        insertLiteralOverride(MINIPLAYER_DOUBLE_TAP_FEATURE_KEY, MiniplayerPatch::getMiniplayerDoubleTapAction)
    }

    if (!is_21_30_or_greater) {
        insertLiteralOverride(MINIPLAYER_DRAG_DROP_FEATURE_KEY, MiniplayerPatch::getMiniplayerDragAndDrop)
        insertLiteralOverride(MINIPLAYER_ROUNDED_CORNERS_FEATURE_KEY, MiniplayerPatch::getRoundedCorners)
        insertLiteralOverride(MINIPLAYER_HORIZONTAL_DRAG_FEATURE_KEY, MiniplayerPatch::getHorizontalDrag)
        insertLiteralOverride(MINIPLAYER_ANIMATED_EXPAND_FEATURE_KEY, MiniplayerPatch::getMaximizeAnimation)
    }

    // Core minimal miniplayer & bounds repositioning hooks.
    val controlsLayoutField = ::miniplayerControlsLayoutField.field
    MiniplayerControlsFingerprint.hookMethod {
        after { param ->
            val controlsLayout = controlsLayoutField.get(param.thisObject) as? ViewGroup ?: return@after
            MinimalMiniplayerPatch.setLegacyControls(controlsLayout)
        }
    }

    MiniplayerControlsVisibilityFingerprint.hookMethod {
        after { param ->
            val controlsLayout = controlsLayoutField.get(param.thisObject) as? ViewGroup ?: return@after
            val visibility = MinimalMiniplayerPatch.getLegacyControlsVisibility(View.GONE)
            if (visibility != View.GONE) {
                controlsLayout.visibility = visibility
            }
        }
    }

    val previousRectField = ::miniplayerPreviousRectField.field
    val rectField = ::miniplayerRectField.field
    val repositionMethod = MiniplayerHorizontalRepositionFingerprint.method
    val boundsProxies = Collections.synchronizedMap(
        WeakHashMap<Any, MinimalMiniplayerPatch.MiniplayerBoundsController>(),
    )
    val inReposition = ThreadLocal<Boolean>()

    MiniplayerHorizontalRepositionFingerprint.hookMethod {
        before { param ->
            val controller = param.thisObject ?: return@before
            val proxy = synchronized(boundsProxies) {
                boundsProxies.getOrPut(controller) {
                    BoundsControllerProxy(controller, repositionMethod)
                }
            }
            MinimalMiniplayerPatch.setBoundsController(proxy)

            val inputRect = param.args[0] as? Rect ?: return@before
            val previousRect = previousRectField.get(controller) as? Rect
            var updated = if (previousRect != null) {
                MiniplayerPatch.blockOffscreenMiniplayerHorizontalReposition(inputRect, previousRect)
            } else {
                inputRect
            }
            updated = MinimalMiniplayerPatch.getMinimalBarBounds(updated)
            param.args[0] = updated
            inReposition.set(true)
        }
        after {
            inReposition.remove()
        }
    }

    installOptionalCapability("minimal video rect aspect ratio") {
        ::miniplayerHorizontalRepositionAspectRatioMethods.dexMethodList.forEach { method ->
            method.hookMethod {
                after { param ->
                    if (inReposition.get() == true) {
                        val videoRect = param.args[2] as? Rect ?: return@after
                        MinimalMiniplayerPatch.applyVideoRect(videoRect)
                    }
                }
            }
        }
    }

    MiniplayerOffscreenHandlerFingerprint.hookMethod {
        before { param ->
            val bounds = MinimalMiniplayerPatch.getMiniplayerBounds(
                param.args[0] as Int,
                param.args[1] as Int,
                param.args[2] as Int,
                param.args[3] as Int,
            )
            param.args[0] = bounds.left
            param.args[1] = bounds.top
            param.args[2] = bounds.right
            param.args[3] = bounds.bottom
            if (MiniplayerPatch.getHorizontalDrag()) {
                (rectField.get(param.thisObject) as? Rect)
                    ?.set(bounds.left, bounds.top, bounds.right, bounds.bottom)
                param.result = null
            }
        }
    }

    hookAdaptiveFormat(MinimalMiniplayerPatch::setVideoAspectRatio)

    // Disable resuming startup miniplayer ("Continue watching").
    if (is_21_43_or_greater) {
        installOptionalCapability("disable resuming startup miniplayer") {
            val resumeCheckMethod = ::showMiniplayerCommandResumeCheckMethod.method
            ShowMiniplayerCommandFingerprint.hookMethod {
                before { param ->
                    if (!MiniplayerPatch.disableResumingStartupMiniPlayer()) return@before
                    val isResume = resumeCheckMethod.invoke(param.thisObject, param.args[1]) as? Boolean
                        ?: return@before
                    if (isResume) {
                        param.result = null
                    }
                }
            }
        }
    }

    // Drag and drop toggle (21.30+).
    if (is_21_30_or_greater) {
        installOptionalCapability("drag and drop") {
            MiniplayerDragAndDropFingerprint.hookMethod {
                before { param ->
                    val event = param.args[1] as? MotionEvent ?: return@before
                    if (MiniplayerPatch.getMiniplayerDragAndDrop(event.actionMasked)) {
                        param.result = false
                    }
                }
            }
        }
    }

    // Rounded corners toggle (21.30+).
    if (is_21_30_or_greater) {
        installOptionalCapability("rounded corners") {
            val roundedCornersFingerprint = when {
                is_21_45_or_greater -> MiniplayerRoundedCornersFingerprint
                is_21_44_or_greater -> MiniplayerRoundedCorners2144Fingerprint
                else -> MiniplayerRoundedCornersLegacyFingerprint
            }
            roundedCornersFingerprint.hookMethod {
                before { param ->
                    if (MiniplayerPatch.getRoundedCorners()) {
                        (param.args[0] as? View)?.clipToOutline = true
                        param.result = null
                    }
                }
            }
        }
    }

    // Horizontal drag offscreen validator, playback pause, and offscreen touch restore.
    if (is_21_30_or_greater) {
        installOptionalCapability("horizontal drag offscreen validator") {
            MiniplayerOffscreenRectValidatorFingerprint.hookMethod {
                before { param ->
                    if (MiniplayerPatch.getHorizontalDrag()) {
                        param.result = false
                    }
                }
            }
        }
    }

    installOptionalCapability("horizontal drag playback") {
        val controllerField = ::miniplayerHorizontalDragControllerField.field
        val updateCornerMethod = ::miniplayerHorizontalDragUpdateCornerMethod.method
        MiniplayerHorizontalDragAnimationEndFingerprint.hookMethod {
            before { param ->
                if (MiniplayerPatch.pausePlaybackWithHorizontalDrag()) {
                    val controller = controllerField.get(param.thisObject)
                    if (controller != null) {
                        updateCornerMethod.invoke(controller)
                    }
                    param.result = null
                }
            }
        }
    }

    installOptionalCapability("offscreen touch restore") {
        NextGenWatchLayoutOnInterceptTouchEventFingerprint.hookMethod {
            before { param ->
                val event = param.args[0] as? MotionEvent ?: return@before
                MiniplayerPatch.enableOffScreenMiniplayerButtonPressed(event)
            }
        }
    }

    // Snap to sides and keep position on scroll / layout / bottom bar changes.
    installOptionalCapability("snap to sides and keep position") {
        val snapToCornerFingerprint = if (is_21_46_or_greater) {
            MiniplayerSnapToCornerFingerprint
        } else {
            MiniplayerSnapToCornerLegacyFingerprint
        }
        val cornerRectMethod = if (is_21_46_or_greater) {
            ::miniplayerCornerRectMethod.method
        } else {
            ::miniplayerLegacyCornerRectMethod.method
        }
        val cornerValues = cornerRectMethod.parameterTypes.single().enumConstants!!
        val destinationField = ::miniplayerDestinationRectField.field
        val animatorField = ::miniplayerAnimatorField.field
        val layoutRectMethod = ::miniplayerLayoutRectMethod.method

        val cornerProxies = Collections.synchronizedMap(
            WeakHashMap<Any, MiniplayerPatch.MiniplayerCornerController>(),
        )
        fun proxyFor(controller: Any): MiniplayerPatch.MiniplayerCornerController =
            synchronized(cornerProxies) {
                cornerProxies.getOrPut(controller) {
                    CornerControllerProxy(
                        controller = controller,
                        rectField = rectField,
                        destinationField = destinationField,
                        animatorField = animatorField,
                        cornerRectMethod = cornerRectMethod,
                        cornerValues = cornerValues,
                    )
                }
            }

        val cornerMode = ThreadLocal.withInitial { CORNER_MODE_NONE }

        cornerRectMethod.hookMethod {
            after { param ->
                val mode = cornerMode.get() ?: CORNER_MODE_NONE
                if (mode != CORNER_MODE_SNAP && mode != CORNER_MODE_BOTTOM_BAR) return@after
                val controller = param.thisObject ?: return@after
                val target = param.result as? Rect ?: return@after
                cornerMode.set(CORNER_MODE_NONE)
                try {
                    if (mode == CORNER_MODE_SNAP) {
                        MiniplayerPatch.snapToSide(proxyFor(controller), target)
                    } else {
                        MiniplayerPatch.keepPositionOnBottomBarChange(proxyFor(controller), target)
                    }
                } finally {
                    cornerMode.set(mode)
                }
            }
        }

        layoutRectMethod.hookMethod {
            after { param ->
                val mode = cornerMode.get() ?: CORNER_MODE_NONE
                if (mode != CORNER_MODE_LAYOUT && mode != CORNER_MODE_BOTTOM_BAR) return@after
                val controller = param.thisObject ?: return@after
                val target = param.result as? Rect ?: return@after
                cornerMode.set(CORNER_MODE_NONE)
                try {
                    if (mode == CORNER_MODE_LAYOUT) {
                        MiniplayerPatch.keepPositionOnLayout(proxyFor(controller), target)
                    } else {
                        MiniplayerPatch.keepPositionOnBottomBarChange(proxyFor(controller), target)
                    }
                } finally {
                    cornerMode.set(mode)
                }
            }
        }

        snapToCornerFingerprint.hookMethod {
            before { cornerMode.set(CORNER_MODE_SNAP) }
            after { cornerMode.remove() }
        }

        MiniplayerLayoutFingerprint.hookMethod {
            before { cornerMode.set(CORNER_MODE_LAYOUT) }
            after { cornerMode.remove() }
        }

        MiniplayerBottomBarChangeFingerprint.hookMethod {
            before { cornerMode.set(CORNER_MODE_BOTTOM_BAR) }
            after { cornerMode.remove() }
        }

        MiniplayerFlingFingerprint.hookMethod {
            before { param ->
                val n = param.args.size
                if (n >= 2) {
                    val vx = param.args[n - 2] as? Float ?: return@before
                    val vy = param.args[n - 1] as? Float ?: return@before
                    MiniplayerPatch.setFlingVelocity(vx, vy)
                }
            }
            after {
                MiniplayerPatch.clearFlingVelocity()
            }
        }
    }

    // Animated expand (21.30+).
    if (is_21_30_or_greater) {
        installOptionalCapability("animated expand") {
            val cornerField = ::miniplayerAnimatedExpandCornerField.field
            val resetMethod = ::miniplayerAnimatedExpandResetMethod.method
            val savedCorner = ThreadLocal<Any?>()
            val skipReset = ThreadLocal<Boolean>()

            MiniplayerAnimatedExpandFingerprint.hookMethod {
                before { param ->
                    if (MiniplayerPatch.getMaximizeAnimation()) {
                        savedCorner.set(cornerField.get(param.thisObject))
                        skipReset.set(true)
                    }
                }
                after {
                    skipReset.remove()
                    savedCorner.remove()
                }
            }

            resetMethod.hookMethod {
                before { param ->
                    if (skipReset.get() == true) {
                        cornerField.set(param.thisObject, savedCorner.get())
                        param.result = null
                    }
                }
            }
        }
    }

    // Suppress list rebuild after exiting fullscreen when size and orientation are unchanged.
    installOptionalCapability("list layout rebuild suppression") {
        val pendingField = ::listLayoutPendingField.field
        val widthField = ::listLayoutWidthField.field
        val heightField = ::listLayoutHeightField.field
        val orientations = Collections.synchronizedMap(WeakHashMap<Any, Int>())

        ListLayoutChangeFingerprint.hookMethod {
            before { param ->
                val controller = param.thisObject ?: return@before
                val listView = param.args[0] as? View ?: return@before
                val lastWidth = widthField.getInt(controller)
                val lastHeight = heightField.getInt(controller)
                if (listView.width == lastWidth && listView.height == lastHeight) {
                    val pending = pendingField.getBoolean(controller)
                    val sizeOrientation = orientations[controller] ?: 0
                    val updated = MiniplayerPatch.getListRebuildPending(listView, pending, sizeOrientation)
                    if (updated != pending) {
                        pendingField.setBoolean(controller, updated)
                    }
                } else {
                    orientations[controller] = MiniplayerPatch.getListOrientation(listView)
                }
            }
        }
    }

    // Modern overlay buttons (expand, close, action).
    installOptionalCapability("modern overlay buttons") {
        val wrapperViewField = ::miniplayerModernButtonWrapperViewField.field
        fun unwrapView(result: Any?): View? = when (result) {
            is View -> result
            null -> null
            else -> wrapperViewField.get(result) as? View
        }

        MiniplayerModernExpandButtonFingerprint.hookMethod {
            after { param ->
                unwrapView(param.result)?.let(MiniplayerPatch::hideMiniplayerExpandClose)
            }
        }
        MiniplayerModernCloseButtonFingerprint.hookMethod {
            after { param ->
                unwrapView(param.result)?.let(MiniplayerPatch::hideMiniplayerExpandClose)
            }
        }
        MiniplayerModernActionButtonFingerprint.hookMethod {
            after { param ->
                unwrapView(param.result)?.let(MiniplayerPatch::hideMiniplayerActionButton)
            }
        }
    }

    // Minimal bar chrome: bar container visibility, seekbar clipping, bottom UI height,
    // watch layout z-order, and playback icon tracking.
    if (is_21_39_or_greater) {
        installOptionalCapability("minimal bar container visibility") {
            val inContainerVisibility = ThreadLocal<Boolean>()
            MiniplayerContainerVisibilityFingerprint.hookMethod {
                before { inContainerVisibility.set(true) }
                after { inContainerVisibility.remove() }
            }
            ::miniplayerContainerVisibilityHelperMethod.method.hookMethod {
                before { param ->
                    if (inContainerVisibility.get() == true) {
                        val view = param.args[0] as? View ?: return@before
                        val show = param.args[1] as? Boolean ?: return@before
                        param.args[1] = MinimalMiniplayerPatch.showBarContainer(view, show)
                    }
                }
            }
        }
    }

    installOptionalCapability("minimal bar seekbar clip") {
        ::seekbarOnDrawFingerprint.method.hookMethod {
            before { param ->
                val view = param.thisObject as? View ?: return@before
                val canvas = param.args[0] as? Canvas ?: return@before
                MinimalMiniplayerPatch.clipSeekbar(view, canvas)
            }
        }
    }

    installOptionalCapability("minimal bar bottom ui height") {
        BottomUiContainerReportHeightFingerprint.hookMethod {
            before { param ->
                val height = param.args[0] as? Int ?: return@before
                MinimalMiniplayerPatch.setBottomUiHeight(height)
            }
        }
    }

    installOptionalCapability("minimal bar watch layout z-order") {
        WatchLayoutChildrenOrderFingerprint.hookMethod {
            after {
                MinimalMiniplayerPatch.onWatchLayoutChildrenOrdered()
            }
        }
    }

    installOptionalCapability("minimal bar playback icon") {
        MiniplayerSetIconsFingerprint.hookMethod {
            after { param ->
                val contentDescId = param.args[1] as? Int ?: return@after
                MinimalMiniplayerPatch.setPlaybackIcon(contentDescId)
                if (is_21_17_or_greater && !is_21_29_or_greater) {
                    (param.thisObject as? ImageView)?.let { imageView ->
                        MiniplayerPatch.overrideMiniplayerActionButtonDrawable(imageView, contentDescId)
                    }
                }
            }
        }
    }
}
