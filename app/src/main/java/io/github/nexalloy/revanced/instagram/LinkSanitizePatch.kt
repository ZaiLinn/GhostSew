// Adapted from SysAdminDoc/HushGram (GPL-3.0): patches/.../instagram/misc/sharelinks/SanitizeSharingLinksPatch.kt
// (runtime-hook port: the build-time call-site reroutes become framework exit hooks and two
// string fingerprints for the permalink parser and the in-app browser's menu handler).
package io.github.nexalloy.revanced.instagram

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.IntentSender
import android.os.Message
import de.robv.android.xposed.XposedHelpers
import io.github.nexalloy.PatchExecutor
import io.github.nexalloy.hookMethod
import io.github.nexalloy.morphe.findMethodDirect
import io.github.nexalloy.morphe.strings
import io.github.nexalloy.patch
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier

/**
 * Removes tracking tags (igsh, igshid, igsi, stkn, fbclid, utm_*) from the links Instagram copies
 * or shares, and opens bio links without Instagram's l.instagram.com click shim. The link still
 * opens the same post, reel, story or profile.
 *
 * Runtime translation of the build-time patch, which rewrote every Instagram call site of the
 * framework exits to extension stand-ins:
 *  - clipboard writes (setPrimaryClip / setText) hook the framework methods themselves,
 *  - share sheets (Intent.createChooser) and direct shares / bio links (every activity start funnels
 *    through Instrumentation.execStartActivity) hook the framework methods too,
 *  - the copy-link permalink is cleaned where the parser stores it (the one unsafeParseFromJson
 *    holding "permalink" and "XDTPermalinkResponse"; its model's Instagram links are rewritten
 *    after the parse), and
 *  - the in-app browser's Share / Copy link messages are cleaned in the handler that carries the
 *    page address (the one handleMessage loading both failure lines).
 * HushGram's SharingDomain option (a forwarding domain for instagram.com links) is not ported;
 * no user input means that feature stays off.
 */
val InstagramSanitizeSharingLinks = patch(
    name = "Sanitize sharing links",
    description = "Removes tracking tags from the links you copy or share, and strips Instagram's " +
        "click shim from bio links. The links still open the same content.",
    use = true,
) {
    hookFailClosed("clipboard") { installClipboardHooks() }
    hookFailClosed("share sheets") { installChooserHooks() }
    hookFailClosed("activity starts") { installActivityStartHooks() }
    hookFailClosed("permalink parser") { installPermalinkParserHook() }
    hookFailClosed("browser menu") { installBrowserMenuHook() }
}

// --- string fingerprints (verified against Instagram 457.0.0.55.73; string literals, not
// --- obfuscated names, so resolution failure is the only guard needed) ---

/** X.0Guy->unsafeParseFromJson on 457: the copy-link answer parser, holding the permalink model. */
private val linkSanitizePermalinkParser = findMethodDirect {
    findMethod {
        matcher {
            name("unsafeParseFromJson")
            strings("permalink", "XDTPermalinkResponse")
            returnType("java.lang.Object")
        }
    }.single()
}

/** X.0Aqe->handleMessage on 457: the main app's handler for the in-app browser's menu messages. */
private val linkSanitizeBrowserMenuHandler = findMethodDirect {
    findMethod {
        matcher {
            name("handleMessage")
            paramTypes("android.os.Message")
            returnType("void")
            strings(
                "failed to retrieve shareUrl, Message object is not a String. Defaulting to empty url",
                "failed to retrieve copyUrl, Message object is not a String. Defaulting to empty url",
            )
        }
    }.single()
}

/** [block] runs, and anything it throws only skips that exit, logged, never the host. */
private fun PatchExecutor.hookFailClosed(exit: String, block: PatchExecutor.() -> Unit) {
    runCatching(block).onFailure { t ->
        igWarn("NexAlloy IG sanitize: $exit hook skipped", t)
    }
}

/** Every clipboard write: the clip's Instagram links cleaned on its way to the system. */
private fun PatchExecutor.installClipboardHooks() {
    val clipboardClass = Class.forName("android.content.ClipboardManager")
    hookConcreteMethod(clipboardClass, "setPrimaryClip", ClipData::class.java) { method ->
        method.hookMethod {
            before { param ->
                val clip = param.args[0] as? ClipData ?: return@before
                val cleaned = LinkSanitizeLinkCleaner.sanitizedClip(clip) ?: return@before
                param.args[0] = cleaned
            }
        }
    }
    // The share sheet's Copy link sets the link as text through the old android.text call, which
    // dispatches to the content ClipboardManager's own setText, so one hook covers both.
    hookConcreteMethod(clipboardClass, "setText", CharSequence::class.java) { method ->
        method.hookMethod {
            before { param ->
                val text = param.args[0] as? CharSequence ?: return@before
                val cleaned = LinkSanitizeLinkCleaner.sanitizedText(text) ?: return@before
                param.args[0] = cleaned
            }
        }
    }
}

/** Every share sheet: the target intent's shared text cleaned before the chooser wraps it. */
private fun PatchExecutor.installChooserHooks() {
    for (parameters in listOf(
        arrayOf(Intent::class.java, CharSequence::class.java),
        arrayOf(Intent::class.java, CharSequence::class.java, IntentSender::class.java),
    )) {
        XposedHelpers.findMethodExactIfExists(Intent::class.java, "createChooser", *parameters)
            ?.hookMethod {
                before { param ->
                    val target = param.args[0] as? Intent ?: return@before
                    param.args[0] = LinkSanitizeLinkCleaner.sanitizedShare(target)
                }
            }
    }
}

/**
 * Every activity start: a share sent straight to one app carries its links in ACTION_SEND's text,
 * a text message carries them in the sms_body extra, and a bio link opens through a l.instagram.com
 * shim. All activity starts funnel through Instrumentation.execStartActivity, whichever Context
 * or Activity Instagram called, so each overload's Intent parameter is cleaned in place.
 */
private fun PatchExecutor.installActivityStartHooks() {
    val instrumented = Class.forName("android.app.Instrumentation")
    val starts = instrumented.declaredMethods.filter { it.name == "execStartActivity" }
    if (starts.isEmpty()) throw NoSuchMethodException("Instrumentation.execStartActivity")
    starts.forEach { method ->
        val intentIndex = method.parameterTypes.indexOfFirst { it == Intent::class.java }
        if (intentIndex < 0) return@forEach
        method.hookMethod {
            before { param ->
                val intent = param.args[intentIndex] as? Intent ?: return@before
                param.args[intentIndex] = LinkSanitizeLinkCleaner.sanitizedStart(intent)
            }
        }
    }
}

/**
 * The link a post or reel's copy-link answer carries: the parser's model holds it in a String
 * field, so every Instagram web link in the built model is cleaned after the parse. Non-link
 * fields keep their values; a model this can't read goes out as it was built.
 */
private fun PatchExecutor.installPermalinkParserHook() {
    val parser = ::linkSanitizePermalinkParser.memberOrNull
        ?: throw NoSuchMethodException("permalink parser not found")
    parser.hookMethod {
        after { param ->
            val model = param.result ?: return@after
            var fields: List<Field> = emptyList()
            var type: Class<*>? = model.javaClass
            while (type != null) {
                fields += type.declaredFields.filter {
                    it.type == String::class.java && !Modifier.isStatic(it.modifiers)
                }
                type = type.superclass
            }
            for (field in fields) {
                runCatching {
                    field.isAccessible = true
                    val value = field.get(model) as? String ?: return@runCatching
                    val cleaned = LinkSanitizeLinkCleaner.sanitizeShared(value) ?: return@runCatching
                    if (cleaned != value) field.set(model, cleaned)
                }
            }
        }
    }
}

/**
 * The page address the in-app browser's menu sends for Share and Copy link: the handler's message
 * carries it as its obj, so a web link is cleaned before the share sheet or the clipboard sees it.
 * Messages that carry something else keep what they carry.
 */
private fun PatchExecutor.installBrowserMenuHook() {
    val handler = ::linkSanitizeBrowserMenuHandler.memberOrNull
        ?: throw NoSuchMethodException("browser menu handler not found")
    handler.hookMethod {
        before { param ->
            val message = param.args[0] as? Message ?: return@before
            val address = message.obj as? String ?: return@before
            val cleaned = LinkSanitizeLinkCleaner.browserLink(address) ?: return@before
            if (cleaned != address) message.obj = cleaned
        }
    }
}

/**
 * Hooks [methodName] on [target] when it exists there with [parameterTypes] and has a body; an
 * abstract or missing method throws, which the caller's fail-closed wrapper logs and skips.
 */
private fun hookConcreteMethod(
    target: Class<*>,
    methodName: String,
    vararg parameterTypes: Class<*>,
    hook: (Method) -> Unit,
) {
    val method = XposedHelpers.findMethodExactIfExists(target, methodName, *parameterTypes)
        ?: throw NoSuchMethodException("$target.$methodName")
    if (Modifier.isAbstract(method.modifiers)) {
        throw NoSuchMethodException("$target.$methodName is abstract on this Android release")
    }
    hook(method)
}
