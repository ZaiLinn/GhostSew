/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5590
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package io.github.nexalloy.morphe.reddit.layout.videoquality

import app.morphe.extension.reddit.patches.DefaultVideoQualityPatch
import io.github.nexalloy.hookMethod
import io.github.nexalloy.morphe.reddit.misc.settings.SettingsHook
import io.github.nexalloy.morphe.setExtensionIsPatchIncluded
import io.github.nexalloy.patch

private const val APPLY_DATA_SAVER_LIMIT = "nexAlloyApplyDataSaverLimit"

/**
 * Port of Morphe's `Default video quality` patch (#5590).
 */
val RedditDefaultVideoQuality = patch(
    name = "Default video quality",
    description = "Adds options to set the default video quality on Wi-Fi and mobile networks.",
) {
    dependsOn(SettingsHook)

    val widthField = ::formatWidthField.field.apply { isAccessible = true }
    val heightField = ::formatHeightField.field.apply { isAccessible = true }
    val bitrateField = ::formatBitrateField.field.apply { isAccessible = true }
    val formatsField = ::trackSelectionFormatsField.field.apply { isAccessible = true }
    val isExcludedMethod = runCatching {
        ::trackSelectionIsExcludedMethod.method.apply { isAccessible = true }
    }.getOrNull()
    val dataSaverEnabled = ::dataSaverEnabledField.field.apply { isAccessible = true }

    fun adaptFormat(format: Any): DefaultVideoQualityPatch.VideoFormat =
        object : DefaultVideoQualityPatch.VideoFormat {
            override fun patch_getWidth(): Int = widthField.getInt(format)
            override fun patch_getHeight(): Int = heightField.getInt(format)
            override fun patch_getBitrate(): Int = bitrateField.getInt(format)
        }

    fun isExcluded(selection: Any, index: Int, nowMs: Long): Boolean =
        nowMs != Long.MIN_VALUE &&
            isExcludedMethod != null &&
            (isExcludedMethod.invoke(selection, index, nowMs) as? Boolean == true)

    // Intercept determineIdealSelectedIndex(long nowMs, long chunkDurationUs).
    // - Fixed default quality: DefaultVideoQualityPatch.getTrackBitrate returns 0 for tracks at or
    //   below the target resolution and Integer.MAX_VALUE for tracks above it, so the before hook
    //   selects the first non-excluded track with bitrate == 0 (or the lowest non-excluded track).
    // - Automatic quality with Data Saver limit removed: let ExoPlayer pick an index using real
    //   bandwidth estimation, then in after enforce the Data Saver cap by falling down to the
    //   first non-excluded track whose getTrackBitrate != Integer.MAX_VALUE (or lowest allowed).
    AdaptiveTrackSelectionIdealIndexFingerprint.hookMethod {
        before { param ->
            if (DefaultVideoQualityPatch.isCacheAwareTrackSelectionEnabled()) {
                if (DefaultVideoQualityPatch.isDataSaverVideoLimitRemoved()) {
                    param.setObjectExtra(APPLY_DATA_SAVER_LIMIT, true)
                }
                return@before
            }

            val selection = param.thisObject ?: return@before
            val formats = formatsField.get(selection) as? Array<*> ?: return@before
            if (formats.isEmpty()) return@before

            val first = formats[0] ?: return@before
            if (widthField.getInt(first) <= 0 || heightField.getInt(first) <= 0) {
                // Not a video track selection (e.g. audio).
                return@before
            }

            val nowMs = (param.args.firstOrNull() as? Long) ?: Long.MIN_VALUE
            var lowestAllowedIndex = 0
            for (i in formats.indices) {
                if (isExcluded(selection, i, nowMs)) continue

                val format = formats[i] ?: continue
                if (DefaultVideoQualityPatch.getTrackBitrate(adaptFormat(format)) == 0) {
                    param.result = i
                    return@before
                }
                lowestAllowedIndex = i
            }
            param.result = lowestAllowedIndex
        }

        after { param ->
            if (param.hasThrowable()) return@after
            if (param.getObjectExtra(APPLY_DATA_SAVER_LIMIT) != true) return@after

            val selectedIndex = param.result as? Int ?: return@after
            val selection = param.thisObject ?: return@after
            val formats = formatsField.get(selection) as? Array<*> ?: return@after
            if (selectedIndex !in formats.indices) return@after

            val first = formats[0] ?: return@after
            if (widthField.getInt(first) <= 0 || heightField.getInt(first) <= 0) {
                // Not a video track selection (e.g. audio).
                return@after
            }

            val selectedFormat = formats[selectedIndex] ?: return@after
            if (DefaultVideoQualityPatch.getTrackBitrate(adaptFormat(selectedFormat)) != Int.MAX_VALUE) {
                return@after
            }

            val nowMs = (param.args.firstOrNull() as? Long) ?: Long.MIN_VALUE
            var lowestAllowedIndex = selectedIndex
            for (i in (selectedIndex + 1) until formats.size) {
                if (isExcluded(selection, i, nowMs)) continue

                val format = formats[i] ?: continue
                if (DefaultVideoQualityPatch.getTrackBitrate(adaptFormat(format)) != Int.MAX_VALUE) {
                    param.result = i
                    return@after
                }
                lowestAllowedIndex = i
            }
            param.result = lowestAllowedIndex
        }
    }

    // Remove the Data Saver video size limit when a custom default quality is configured.
    DataSaverVideoLimitFingerprint.hookMethod {
        before { param ->
            val enabled = dataSaverEnabled.getBoolean(param.thisObject)
            val adjusted = DefaultVideoQualityPatch.isDataSaverVideoLimitEnabled(enabled)
            if (adjusted != enabled) {
                dataSaverEnabled.setBoolean(param.thisObject, adjusted)
            }
        }
    }

    // The cache-aware track selection override (Reddit 2026.47.0+) is not supported on
    // 2026.39.1: com.reddit.exokit.internal.abr.ChunkCoverage and both of its fingerprints
    // do not exist in this version, so the block was removed.

    setExtensionIsPatchIncluded(DefaultVideoQualityPatch::class.java)
}
