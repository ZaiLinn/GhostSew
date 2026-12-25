// Adapted from SysAdminDoc/HushGram (GPL-3.0): patches/instagram/stories/quality/UploadStoriesAtFullQualityPatch.kt
// and extensions/instagram/.../stories/StoryUploadQuality.java.
// Runtime-hook port for NexAlloy: the bytecode patch injected yes/no helpers into the
// per-upload high-quality check and the bitrate setter; here the check's answer is
// replaced after it returns and the bitrate fields are raised after the setter runs.
// The sub-choices of the original (resolution, frame rate, photo quality, photo size)
// default to "Instagram's own" and are not ported; the fixed bitrate floor below covers
// the task's 高码率 requirement.
package io.github.nexalloy.revanced.instagram

import app.morphe.extension.shared.Logger
import io.github.nexalloy.hookMethod
import io.github.nexalloy.patch





/** The ShareType Instagram gives a story posted to your story. */
private const val STORY_UPLOAD_STORY = "STORY"

/**
 * The least video bitrate a covered upload is prepared at, fixed: HushGram's own default
 * was "Instagram's own" (which leaves the 9 Mbps its high-quality path settles on); the
 * port raises it to 16 Mbps as a fixed higher default.
 */
internal const val STORY_UPLOAD_BITRATE_FLOOR = 16_000_000

/**
 * Sends the video stories you post at 1080p and a higher bitrate, as Instagram does with
 * its own Upload at highest quality setting on (Instagram 457 and 459).
 *
 * Before a video is transcoded for upload, Instagram's per-upload transcode settings ask
 * whether the upload gets the high quality treatment; for a story the answer is that
 * setting. A yes lifts the story's width cap from 720 to 1080 and its bitrate to
 * 9 Mbps, the values a post or a reel gets with the setting on. This patch answers yes
 * for a story, and raises the bitrate the setter settles on to at least
 * [STORY_UPLOAD_BITRATE_FLOOR] bps. Every server gate read after the check keeps
 * Instagram's own answer, so the 1440 experiment and the server's own caps still decide
 * where they apply.
 *
 * Instagram still re-encodes every story video on its servers, so the yes improves the
 * source it works from, not the size viewers get.
 */
val InstagramUploadStoriesAtFullQuality = patch(
    name = "Upload stories at full quality",
    description = "Sends the video stories you post at 1080p and a bitrate of at least 16 Mbps, as Instagram does " +
        "with its own Upload at highest quality setting on. Instagram still shrinks story videos on its servers, " +
        "so viewers see a small difference. (Instagram 457 and 459)",
    supportedVersions = instagramVersions,
) {
    val bindings = runCatching { IgxMediaBindings.resolveStoryUpload(classLoader) }
        .getOrElse {
            Logger.printException({ "Upload stories at full quality: missing bindings, installing nothing" }, it)
            return@patch
    }

    // The high quality check: answer yes for a story.
    bindings.checkMethod.hookMethod {
        after { param ->
            try {
                if (param.result == false && bindings.isStory(param.thisObject)) {
                    param.result = true
                }
            } catch (t: Throwable) {
                Logger.printException({ "Upload stories at full quality: check hook failed" }, t)
            }
        }
    }

    // The bitrate setter: raise what it settled on for a story.
    bindings.bitrateSetter.hookMethod {
        after { param ->
            try {
                bindings.raiseStoryBitrate(param.thisObject, param.args[0], STORY_UPLOAD_BITRATE_FLOOR)
            } catch (t: Throwable) {
                Logger.printException({ "Upload stories at full quality: bitrate hook failed" }, t)
            }
        }
    }

    Logger.printInfo { "Upload stories at full quality installed (Instagram $installedVersionName)" }
}

