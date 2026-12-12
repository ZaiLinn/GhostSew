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

/** Instagram release the upload-quality bindings were verified against. */
internal const val STORY_UPLOAD_SUPPORTED_INSTAGRAM_VERSION = "457.0.0.55.73"

/**
 * The per-upload transcode settings check: an instance ()Z method of the upload's
 * transcode-parameter holder that asks the high_quality_media_upload pref reader and
 * switches on the ShareType ordinal.
 */
private const val STORY_UPLOAD_CHECK_CLASS = "X.0akU"
private const val STORY_UPLOAD_CHECK_METHOD = "A08"

/** The instance field of [STORY_UPLOAD_CHECK_CLASS] holding the upload's ShareType. */
private const val STORY_UPLOAD_SHARE_TYPE_FIELD = "A02"

/**
 * The bitrate setter: the method of the check's class that asks the check and loads the
 * 9,000,000 bps high-quality bitrate, writing it into the transcode params its one
 * argument holds.
 */
private const val STORY_UPLOAD_BITRATE_SETTER = "A07"

/** The setter's argument's field holding the transcode params, and the params' two bitrate fields. */
private const val STORY_UPLOAD_PARAMS_FIELD = "A02"
private const val STORY_UPLOAD_BITRATE_FIELD_A = "A01"
private const val STORY_UPLOAD_BITRATE_FIELD_B = "A04"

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
 * its own Upload at highest quality setting on (Instagram 457.0.0.55.73 only).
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
        "so viewers see a small difference. (Instagram $STORY_UPLOAD_SUPPORTED_INSTAGRAM_VERSION only)",
) {
    val versionName = installedVersionName
    if (versionName != STORY_UPLOAD_SUPPORTED_INSTAGRAM_VERSION) {
        Logger.printInfo {
            "Upload stories at full quality: unsupported Instagram version $versionName, skipping"
        }
        return@patch
    }

    val bindings = runCatching { StoryUploadBindings.resolve(classLoader) }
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
                bindings.raiseStoryBitrate(param.thisObject, param.args[0])
            } catch (t: Throwable) {
                Logger.printException({ "Upload stories at full quality: bitrate hook failed" }, t)
            }
        }
    }

    Logger.printInfo { "Upload stories at full quality installed (Instagram $STORY_UPLOAD_SUPPORTED_INSTAGRAM_VERSION)" }
}

/** The 457 upload-quality bindings, resolved fail-closed before anything is hooked. */
private class StoryUploadBindings(
    val checkMethod: java.lang.reflect.Method,
    val bitrateSetter: java.lang.reflect.Method,
) {
    private val shareTypeField: java.lang.reflect.Field
    private val paramsField: java.lang.reflect.Field
    private val bitrateFieldA: java.lang.reflect.Field
    private val bitrateFieldB: java.lang.reflect.Field

    init {
        val owner = checkMethod.declaringClass
        shareTypeField = owner.getDeclaredField(STORY_UPLOAD_SHARE_TYPE_FIELD).apply { isAccessible = true }
        val paramsType = bitrateSetter.parameterTypes.single()
        paramsField = paramsType.getDeclaredField(STORY_UPLOAD_PARAMS_FIELD).apply { isAccessible = true }
        val paramsClass = paramsField.type
        bitrateFieldA = paramsClass.getDeclaredField(STORY_UPLOAD_BITRATE_FIELD_A).apply { isAccessible = true }
        bitrateFieldB = paramsClass.getDeclaredField(STORY_UPLOAD_BITRATE_FIELD_B).apply { isAccessible = true }
    }

    /** Whether [holder]'s upload is a story posted to your story. */
    fun isStory(holder: Any?): Boolean {
        if (holder == null) return false
        val shareType = runCatching { shareTypeField.get(holder) }.getOrNull() ?: return false
        return (shareType as? Enum<*>)?.name == STORY_UPLOAD_STORY
    }

    /** Raises the bitrate the setter wrote for a story to the fixed floor, when it wrote less. */
    fun raiseStoryBitrate(holder: Any?, setterArg: Any?) {
        if (holder == null || setterArg == null) return
        if (!isStory(holder)) return
        val params = paramsField.get(setterArg) ?: return
        val bitrate = bitrateFieldA.getInt(params)
        if (bitrate <= 0 || bitrate >= STORY_UPLOAD_BITRATE_FLOOR) return
        bitrateFieldA.setInt(params, STORY_UPLOAD_BITRATE_FLOOR)
        bitrateFieldB.setInt(params, STORY_UPLOAD_BITRATE_FLOOR)
    }

    companion object {
        fun resolve(loader: ClassLoader): StoryUploadBindings {
            val owner = Class.forName(STORY_UPLOAD_CHECK_CLASS, false, loader)
            val checkMethod = owner.declaredMethods.single {
                it.name == STORY_UPLOAD_CHECK_METHOD &&
                    it.returnType == Boolean::class.javaPrimitiveType &&
                    it.parameterCount == 0
            }.apply { isAccessible = true }
            val bitrateSetter = owner.declaredMethods.single {
                it.name == STORY_UPLOAD_BITRATE_SETTER && it.parameterCount == 1
            }.apply { isAccessible = true }
            return StoryUploadBindings(checkMethod, bitrateSetter)
        }
    }
}
