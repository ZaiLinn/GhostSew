package io.github.nexalloy.morphe.youtube.video.skipsilence

import app.morphe.extension.shared.patches.SkipSilencePatch
import io.github.nexalloy.hookMethod
import io.github.nexalloy.morphe.AccessFlags
import io.github.nexalloy.morphe.Fingerprint
import io.github.nexalloy.morphe.Opcode
import io.github.nexalloy.morphe.findFieldDirect
import io.github.nexalloy.morphe.findMethodDirect
import io.github.nexalloy.morphe.fieldAccess
import io.github.nexalloy.morphe.shared.misc.settings.preference.ListPreference
import io.github.nexalloy.morphe.shared.misc.settings.preference.SwitchPreference
import io.github.nexalloy.morphe.shared.misc.settings.preference.noTitleUnsortedPreferenceCategory
import io.github.nexalloy.morphe.youtube.misc.playservice.VersionCheck
import io.github.nexalloy.morphe.youtube.misc.playservice.is_20_49_or_greater
import io.github.nexalloy.morphe.youtube.misc.settings.PreferenceScreen
import io.github.nexalloy.patch
import org.luckypray.dexkit.result.FieldData
import java.lang.reflect.Field
import java.lang.reflect.Modifier
import java.nio.ByteBuffer
import java.util.Collections
import java.util.WeakHashMap

internal class AdaptiveSilenceThreshold<K : Any> {
    private val baseThresholds = Collections.synchronizedMap(WeakHashMap<K, Short>())

    fun recordBase(key: K, value: Short) {
        baseThresholds[key] = value
    }

    fun apply(
        key: K,
        current: () -> Short,
        adapt: (Short) -> Short,
        write: (Short) -> Unit,
    ) {
        val currentValue = current()
        val base = baseThresholds[key] ?: currentValue.also { baseThresholds[key] = it }
        val adapted = adapt(base)
        if (adapted != currentValue) write(adapted)
    }
}

/**
 * The field that stores the silence skipping flag read by
 * [ApplySkipSilenceFingerprint]'s method.
 */
internal val skipSilenceEnabledField = findFieldDirect {
    ApplySkipSilenceFingerprint.instructionMatches[1].instruction.fieldRef!!
}

/**
 * DefaultAudioSink's setSkipSilenceEnabled, which stores the flag read by
 * [ApplySkipSilenceFingerprint]'s method. Other boolean setters of the class have the same signature.
 */
internal fun setSkipSilenceEnabledFingerprint(skipSilenceEnabledField: FieldData) = Fingerprint(
    definingClass = skipSilenceEnabledField.declaredClass.descriptor,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("Z"),
    filters = listOf(
        fieldAccess(
            reference = skipSilenceEnabledField,
            opcode = Opcode.IPUT_BOOLEAN
        )
    )
)

internal val setSkipSilenceEnabledMethod = findMethodDirect {
    setSkipSilenceEnabledFingerprint(skipSilenceEnabledField()).run()
}

/**
 * The threshold level field read by the silence skipping processor's isNoise.
 */
internal val silenceThresholdLevelField = findFieldDirect {
    SilenceSkippingProcessorIsNoiseFingerprint.instructionMatches.first().instruction.fieldRef!!
}

private fun Field.getBooleanOf(instance: Any?): Boolean =
    if (Modifier.isStatic(modifiers)) getBoolean(null) else getBoolean(instance)

private fun Field.setBooleanOf(instance: Any?, value: Boolean) {
    if (Modifier.isStatic(modifiers)) setBoolean(null, value) else setBoolean(instance, value)
}

private fun Field.getShortOf(instance: Any?): Short =
    if (Modifier.isStatic(modifiers)) getShort(null) else getShort(instance)

private fun Field.setShortOf(instance: Any?, value: Short) {
    if (Modifier.isStatic(modifiers)) setShort(null, value) else setShort(instance, value)
}

val SkipSilence = patch(
    name = "Skip silence",
    description = "Adds an option to automatically skip silent pauses in audio playback."
) {
    dependsOn(VersionCheck)

    // Older app versions use an older Media3 with a different silence skipping processor.
    if (is_20_49_or_greater) {
        PreferenceScreen.VIDEO.addPreferences(
            noTitleUnsortedPreferenceCategory(
                SwitchPreference("morphe_skip_silence", summary = true),
                ListPreference("morphe_skip_silence_minimum_pause"),
            )
        )

        val enabledField = ::skipSilenceEnabledField.field
        val thresholdField = ::silenceThresholdLevelField.field
        val adaptiveThreshold = AdaptiveSilenceThreshold<Any>()

        // Upstream transforms the flag where it is read (applyAudioProcessorPlaybackParameters)
        // and where it is stored (setSkipSilenceEnabled). At runtime the same is achieved by
        // transforming the stored field before the reading method runs, and by transforming
        // the setter parameter.
        ApplySkipSilenceFingerprint.hookMethod {
            before {
                enabledField.setBooleanOf(
                    it.thisObject,
                    SkipSilencePatch.isSkipSilenceEnabled(enabledField.getBooleanOf(it.thisObject))
                )
            }
        }

        ::setSkipSilenceEnabledMethod.method.hookMethod {
            before {
                it.args[0] = SkipSilencePatch.isSkipSilenceEnabled(it.args[0] as Boolean)
            }
        }

        // Upstream transforms the constructor parameters:
        // p1 (J) minimum silence duration, p2 (F) retention ratio, p3 (J) max silence,
        // p4 (I) min volume percentage, p5 (S) threshold level.
        SilenceSkippingProcessorConstructorFingerprint.constructor.hookMethod {
            before {
                it.args[0] = SkipSilencePatch.minimumSilenceDurationUs(it.args[0] as Long)
                it.args[1] = SkipSilencePatch.silenceRetentionRatio(it.args[1] as Float)
                it.args[4] = SkipSilencePatch.silenceThresholdLevel(it.args[4] as Short)
            }
            after {
                if (it.hasThrowable()) return@after
                val processor = it.thisObject ?: return@after
                adaptiveThreshold.recordBase(processor, thresholdField.getShortOf(processor))
            }
        }

        // Apply the adaptive threshold once per decoded audio buffer and on flush instead of
        // hooking isNoise(B, B), which runs for every PCM sample on the ExoPlayer playback thread
        // and starves video frame release under LSPosed reflection overhead.
        SilenceSkippingProcessorQueueInputFingerprint.hookMethod {
            before {
                SkipSilencePatch.updateSilenceThresholdLevel(it.args[0] as ByteBuffer)
                val processor = it.thisObject ?: return@before
                adaptiveThreshold.apply(
                    processor,
                    { thresholdField.getShortOf(processor) },
                    SkipSilencePatch::adaptiveSilenceThresholdLevel,
                    { value -> thresholdField.setShortOf(processor, value) },
                )
            }
        }

        // Called when the audio is flushed, such as after seeking or when another video starts.
        SilenceSkippingProcessorFlushFingerprint.hookMethod {
            before {
                SkipSilencePatch.resetSilenceThresholdLevel()
                val processor = it.thisObject ?: return@before
                adaptiveThreshold.apply(
                    processor,
                    { thresholdField.getShortOf(processor) },
                    SkipSilencePatch::adaptiveSilenceThresholdLevel,
                    { value -> thresholdField.setShortOf(processor, value) },
                )
            }
        }
    }
}
