// Adapted from SysAdminDoc/HushGram (GPL-3.0):
// patches/src/main/kotlin/app/morphe/patches/instagram/download/voice/DownloadVoiceMessagesPatch.kt
// ("Download voice messages") and
// extensions/instagram/src/main/java/app/hushgram/extension/instagram/download/VoiceMessage.java.
// The build-time patch injected its offer() call at the model builder's register and its save()
// call first thing in the chat's media saver, and wrote the extension's audio/viewMode bridges as
// smali; the build-time patch has been rewritten as a runtime hook port, so the offer hooks the
// message-kind capability answer the builder asks, the save hooks the saver's entry, and the
// bridges are the reflective reads in VoiceMessageReads.kt (GPL-3.0).
package io.github.nexalloy.revanced.instagram

import io.github.nexalloy.revanced.meta.download.IgxMediaSaver
import io.github.nexalloy.revanced.meta.download.MediaKind
import io.github.nexalloy.revanced.meta.download.MediaSaveRequest

import app.morphe.extension.shared.Logger
import io.github.nexalloy.hookMethod
import io.github.nexalloy.morphe.findMethodDirect
import io.github.nexalloy.morphe.findMethodListDirect
import io.github.nexalloy.morphe.strings
import io.github.nexalloy.patch
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.net.URI

/** What a saved recording is named before its timestamp: IG_voice_message_<ts>.<ext>. */
private const val IGX_VOICE_BASE_NAME = "voice_message"

/**
 * Save in the menu you get when you hold a voice message in a chat, saving the recording through
 * the module's own saver as an audio file under Music/Instagram.
 *
 * Instagram works out once per message which actions that menu may show. For Save it asks the
 * message's kind whether it can be saved, and a voice message always says no; while this patch is
 * on, that answer is turned into a yes for a voice message the server marked permanent whose
 * recording is on Meta's media servers — everything else Instagram checks before it shows Save,
 * such as whether the chat allows it, still decides. A tap on Save hands the message to
 * Instagram's saver, which only knows photos and videos and throws on a voice message; the
 * saver's entry is taken first instead, the recording saved the same way for a permanent voice
 * message and nothing shown otherwise.
 *
 * The obfuscated bindings (the message class, its voice media field, the audio chain) are bound
 * by names disassembly verified on Instagram 457.0.0.55.73, so the whole patch is version-guarded
 * to it and fails closed with a log; the saver's entry is found by its refusal string either way.
 * Fixed defaults (no runtime settings): only a "permanent" view mode gets Save, and the file is
 * named after [IGX_VOICE_BASE_NAME].
 */
val InstagramDownloadVoiceMessages = patch(
    name = "Download voice messages",
    description = "Adds Save to the menu you get when you hold a voice message in a chat, saving " +
        "the recording as an audio file under Music/Instagram. Only a recording anyone in the " +
        "chat can play again gets Save. (Instagram 457 and 459)",
    use = false,
    supportedVersions = instagramVersions,
) {
    val versionName = installedVersionName
    val reads = runCatching { IgxVoiceReads.resolve(classLoader) }.getOrElse { t ->
        Logger.printException(
            { "Download voice messages: missing hook points on $versionName, installing nothing" }, t,
        )
        return@patch
    }

    // 1. The Save row's offer: the capability the menu's Save flag is built from, asked of the
    //    message's kind with the account and the message. Its implementations all answer no on
    //    457; a no for a permanent voice message becomes a yes here.
    val canSave = ::voiceMessageCanSaveImpls.dexMethodList
        .map { runCatching { it.toMember() }.getOrNull() }
        .filterIsInstance<Method>()
        .filter { !Modifier.isAbstract(it.modifiers) }
    if (canSave.isEmpty()) {
        Logger.printException {
            "Download voice messages: no message-kind save capability found, Save won't be offered"
        }
    } else {
        canSave.forEach { capability ->
            capability.hookMethod {
                after { param ->
                    try {
                        if (param.result == true) return@after
                        val message = param.args.getOrNull(1) ?: return@after
                        val address = reads.audioUrl(message) ?: return@after
                        if (!reads.isPermanent(message) || !IgxMediaSaver.isAllowedMediaUrl(address)) return@after
                        param.result = true
                    } catch (t: Throwable) {
                        Logger.printException({ "Download voice messages: offering Save failed" }, t)
                    }
                }
            }
        }
        Logger.printInfo {
            "Download voice messages: offering Save through ${canSave.size} message-kind capabilities"
        }
    }

    // 2. The saver's entry, taken before Instagram's own save can throw on a voice message.
    val entry = ::voiceMessageSaverEntry.memberOrNull as? Method
    if (entry == null) {
        Logger.printException {
            "Download voice messages: the chat's media saver entry not found, taps on Save pass through"
        }
        return@patch
    }
    val request = voiceMessageRequestHolder(entry, reads.messageClass)
    if (request == null) {
        Logger.printException {
            "Download voice messages: the saver's request holding the message not found, taps on Save pass through"
        }
        return@patch
    }
    val (requestIndex, requestField) = request
    entry.hookMethod {
        before { param ->
            var taken = false
            try {
                val holder = param.args.getOrNull(requestIndex)
                val message = if (holder != null) IgxReflect.get(holder, requestField) else null
                val address = reads.audioUrl(message)
                taken = address != null
                if (taken && reads.isPermanent(message)) {
                    val uri = runCatching { URI(address!!.trim()) }.getOrNull()
                    if (uri == null || !IgxMediaSaver.isAllowedMediaUrl(address)) {
                        IgxMediaSaver.toast(appContext, "无法保存此语音消息", "Couldn't save this voice message")
                    } else {
                        IgxMediaSaver.enqueue(
                            appContext,
                            MediaSaveRequest(uri, MediaKind.AUDIO, IGX_VOICE_BASE_NAME),
                            queuedToast = "正在下载语音，保存到 Music/Instagram" to
                                "Downloading audio to Music/Instagram",
                            doneToast = "已保存到 Music/Instagram" to "Saved to Music/Instagram",
                        )
                    }
                }
            } catch (t: Throwable) {
                Logger.printException({ "Download voice messages: taking the save tap failed" }, t)
            } finally {
                // Instagram's saver only knows photos and videos, so a voice message is always
                // taken here — kept and saved, or taken and let go without a word.
                if (taken) param.result = null
            }
        }
    }

    Logger.printInfo { "Download voice messages installed (Instagram $versionName)" }
}

/**
 * The saver's request holding the message: the entry's parameter whose class keeps exactly one
 * instance field of the message type. The checker reads its request third on 457, so that
 * parameter is tried first. Null when there isn't exactly one.
 */
private fun voiceMessageRequestHolder(entry: Method, messageClass: Class<*>): Pair<Int, Field>? {
    val params = entry.parameterTypes
    fun fieldOf(type: Class<*>): Field? = type.declaredFields
        .filter { !Modifier.isStatic(it.modifiers) && it.type == messageClass }
        .singleOrNull()?.apply { isAccessible = true }
    params.getOrNull(2)?.let { type -> fieldOf(type)?.let { return 2 to it } }
    val holders = params.withIndex().mapNotNull { (index, type) -> fieldOf(type)?.let { index to it } }
    return holders.singleOrNull()
}

// --- string-driven fingerprints, all verified against 457.0.0.55.73 ---

/**
 * The check of a message's kind in the chat's media saver (X.0UOB.A04 on 457), found by the
 * refusal it throws on a message it doesn't know.
 */
private val voiceMessageSaverCheck = findMethodDirect {
    findMethod {
        matcher {
            strings("Invalid message contentType: ")
        }
    }.single()
}

/**
 * The saver's entry (X.0UOB.A03 on 457): the one other static method of the checker's class
 * taking the checker's own parameters.
 */
private val voiceMessageSaverEntry = findMethodDirect {
    val check = voiceMessageSaverCheck()
    val params = check.paramTypeNames
    findMethod {
        matcher {
            declaredClass(check.className)
            paramTypes(*params.toTypedArray())
            returnType("void")
        }
    }.filter { it.name != check.name }.single()
}

/**
 * Every implementation of the capability the menu's Save flag is built from
 * (X.0mwr.AcV(UserSession, message)Z and its 37 concrete per-kind answers on 457), hooked where
 * they answer; the abstract interface declaration itself is filtered out at hook time.
 */
private val voiceMessageCanSaveImpls = findMethodListDirect {
    val modern = isInstagram459
    findMethod {
        matcher {
            name(if (modern) "AP0" else "AcV")
            paramTypes("com.instagram.common.session.UserSession", if (modern) "X.02Pk" else IGX_VOICE_MESSAGE_CLASS)
            returnType("boolean")
        }
    }.filterNot { Modifier.isAbstract(it.modifiers) }
}
