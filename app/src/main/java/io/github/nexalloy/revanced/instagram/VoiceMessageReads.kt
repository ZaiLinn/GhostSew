// Adapted from SysAdminDoc/HushGram (GPL-3.0):
// patches/src/main/kotlin/app/morphe/patches/instagram/download/voice/DownloadVoiceMessagesPatch.kt
// (findVoiceReads / findVoiceSaver) and
// extensions/instagram/src/main/java/app/hushgram/extension/instagram/download/VoiceMessage.java.
// The build-time patch wrote the extension's audio/viewMode bridge bodies as smali reading
// Instagram's own fields; the build-time patch has been rewritten as a runtime hook port, so
// those bridges become plain reflective reads of the same chain (GPL-3.0).
package io.github.nexalloy.revanced.instagram

import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier

/** The direct message class of Instagram 457 (X.02wO on 457.0.0.55.73, verified by disassembly). */
internal const val IGX_VOICE_MESSAGE_CLASS = "X.02wO"

/** The view mode of a recording anyone in the chat can play again; HushGram's fixed choice. */
internal const val IGX_VOICE_PERMANENT_VIEW_MODE = "permanent"

/** The pando schema a voice message's own Media is read as its audio model tree in. */
private const val IGX_VOICE_AUDIO_SCHEMA = "itas-android"

/** The model type id of that read on 457 (the const beside Media.ATW in the player, 0x1ce524e1). */
private const val IGX_VOICE_AUDIO_TYPE = 0x1ce524e1

/**
 * The reads off a direct message that Instagram's own voice player makes (StellaDirectMessagingService's
 * binder on 457.0.0.55.73): the message's voice media, that media's own Media read as the "itas-android"
 * audio model tree, the audio model's source, and the source's address — plus the voice media's view_mode.
 * Every member is resolved by the names disassembly verified on 457 with its shape checked, all inside
 * runCatching by the caller, so any rename skips this port's hooks cleanly.
 */
internal class IgxVoiceReads private constructor(
    val messageClass: Class<*>,
    private val voiceMediaField: Field,
    private val mediaField: Field,
    private val viewModeField: Field,
    private val mediaTreeRead: Method,
    private val audioModelStep: Method?,
    private val audioSourceField: Field?,
    private val audioSourceGetter: Method,
) {
    companion object {
        fun resolve(loader: ClassLoader): IgxVoiceReads {
            val modern = loader.isInstagram459
            val messageClass = IgxReflect.clazz(loader, if (modern) "X.02Pk" else IGX_VOICE_MESSAGE_CLASS)
            // X.02wO.A0L -> X.07Qx, the voice media (verified in the player's reads on 457).
            val voiceMediaField = IgxReflect.field(messageClass, "A0L")
            val voiceMediaClass = voiceMediaField.type
            // X.07Qx.A02 -> Media, and X.07Qx.A0D -> the view_mode string the parser kept.
            val mediaClass = IgxReflect.clazz(loader, if (modern) MEDIA_459 else "com.instagram.feed.media.Media")
            val mediaField = IgxReflect.field(voiceMediaClass, "A02")
            require(mediaClass.isAssignableFrom(mediaField.type)) { "voice media's media field is ${mediaField.type}" }
            val viewModeField = IgxReflect.field(voiceMediaClass, "A0D")
            require(viewModeField.type == String::class.java) { "voice media's view mode field is ${viewModeField.type}" }
            if (modern) {
                // 459 exposes AudioInfoIntf directly under the media's audio key.
                val audio = loader.loadClass("com.instagram.api.schemas.AudioInfoIntf")
                return IgxVoiceReads(
                    messageClass, voiceMediaField, mediaField, viewModeField,
                    mediaClass.igGetter("ATW"), null, null, IgxReflect.method(audio, "B65"),
                )
            }
            // Media.ATW(schema, type) reads the Media itself as the audio model tree; X.04hC.A01 turns
            // that tree into the audio model; the audio's source interface has the one address getter.
            val mediaTreeRead = IgxReflect.method(
                mediaClass, "ATW", String::class.java, Int::class.javaPrimitiveType!!,
            )
            val audioTreeClass = mediaTreeRead.returnType
            val audioModelStep = IgxReflect.clazz(loader, "X.04hC").declaredMethods.single {
                it.name == "A01" && Modifier.isStatic(it.modifiers) && it.parameterCount == 1 &&
                    it.parameterTypes[0] == audioTreeClass
            }.apply { isAccessible = true }
            val audioSourceField = IgxReflect.field(audioModelStep.returnType, "A08")
            val audioSourceGetter = audioSourceField.type.methods.single {
                it.name == "BIG" && it.parameterCount == 0 && it.returnType == String::class.java
            }.apply { isAccessible = true }
            return IgxVoiceReads(
                messageClass = messageClass,
                voiceMediaField = voiceMediaField,
                mediaField = mediaField,
                viewModeField = viewModeField,
                mediaTreeRead = mediaTreeRead,
                audioModelStep = audioModelStep,
                audioSourceField = audioSourceField,
                audioSourceGetter = audioSourceGetter,
            )
        }
    }

    /** Whether [message] is one of Instagram's direct messages (never mind what kind). */
    fun isMessage(message: Any?): Boolean = message != null && messageClass.isInstance(message)

    /**
     * The address of [message]'s recording, the source the player reads, or null when it isn't a
     * voice message or any read along the chain answers nothing. Never throws.
     */
    fun audioUrl(message: Any?): String? {
        if (!isMessage(message)) return null
        return runCatching {
            val voiceMedia = IgxReflect.get(message, voiceMediaField) ?: return null
            val media = IgxReflect.get(voiceMedia, mediaField) ?: return null
            if (audioModelStep == null || audioSourceField == null) {
                val source = mediaTreeRead.readIgField(media, "audio") ?: return null
                return IgxReflect.invokeOrNull(audioSourceGetter, source) as? String
            }
            val tree = IgxReflect.invoke(mediaTreeRead, media, IGX_VOICE_AUDIO_SCHEMA, IGX_VOICE_AUDIO_TYPE)
                ?: return null
            val audio = IgxReflect.invoke(audioModelStep, null, tree) ?: return null
            val source = IgxReflect.get(audio, audioSourceField) ?: return null
            IgxReflect.invokeOrNull(audioSourceGetter, source) as? String
        }.getOrNull()
    }

    /** The view_mode the server gave [message]'s recording, or null. Never throws. */
    fun viewMode(message: Any?): String? {
        if (!isMessage(message)) return null
        return runCatching {
            val voiceMedia = IgxReflect.get(message, voiceMediaField) ?: return null
            IgxReflect.get(voiceMedia, viewModeField) as? String
        }.getOrNull()
    }

    /**
     * Whether [message]'s recording is one anyone in the chat can play again: only a voice message
     * the server marked [IGX_VOICE_PERMANENT_VIEW_MODE] is offered Save and saved (HushGram's rule;
     * one sent to be played once, or with no mark, keeps Instagram's no).
     */
    fun isPermanent(message: Any?): Boolean = IGX_VOICE_PERMANENT_VIEW_MODE == viewMode(message)
}
