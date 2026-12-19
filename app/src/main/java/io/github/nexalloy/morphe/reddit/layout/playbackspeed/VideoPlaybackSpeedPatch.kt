/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5308
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package io.github.nexalloy.morphe.reddit.layout.playbackspeed

import app.morphe.extension.reddit.patches.VideoPlaybackSpeedPatch
import io.github.nexalloy.morphe.reddit.misc.settings.SettingsHook
import io.github.nexalloy.morphe.setExtensionIsPatchIncluded
import io.github.nexalloy.patch

val RedditVideoPlaybackSpeed = patch(
    name = "Video playback speed",
    description = "Adds an option to show Reddit's playback speed controls in the full-screen video player.",
) {
    dependsOn(SettingsHook)

    val variantClass = classLoader.loadClass("com.reddit.features.VideoPlaybackSpeedVariant")
    val overflowMenu = runCatching {
        variantClass.getDeclaredField("OVERFLOW_MENU").apply { isAccessible = true }.get(null)
    }.getOrNull()
    val combinedWithLock = runCatching {
        variantClass.getDeclaredField("COMBINED_WITH_LOCK").apply { isAccessible = true }.get(null)
    }.getOrNull()

    // VideoPlaybackSpeedParserFingerprint is a shared R8 packed-switch Function1.
    // Track whether VideoPlaybackSpeedVariant.getEntries() ran inside this invocation so
    // we only override the VideoPlaybackSpeedVariant branch (even when original result is null).
    val branches = PlaybackSpeedBranches()
    ::videoPlaybackSpeedGetEntriesMethod.hookMethod {
        before { branches.markSpeedVariant() }
    }

    VideoPlaybackSpeedParserFingerprint.hookMethod {
        before { branches.enter() }
        after {
            if (!branches.exit() || it.hasThrowable()) return@after
            it.result = VideoPlaybackSpeedPatch.getVariant(it.result, overflowMenu, combinedWithLock)
        }
    }

    setExtensionIsPatchIncluded(VideoPlaybackSpeedPatch::class.java)
}

// A nested parser can take a different packed-switch branch on the same thread.
internal class PlaybackSpeedBranches {
    private val frames = ThreadLocal<ArrayDeque<Boolean>>()

    fun enter() {
        val stack = frames.get() ?: ArrayDeque<Boolean>().also { frames.set(it) }
        stack.addLast(false)
    }

    fun markSpeedVariant() {
        val stack = frames.get() ?: return
        stack[stack.lastIndex] = true
    }

    fun exit(): Boolean {
        val stack = frames.get() ?: return false
        val matched = stack.removeLast()
        if (stack.isEmpty()) frames.remove()
        return matched
    }
}
