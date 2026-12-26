// Adapted from SysAdminDoc/HushThreads (GPL-3.0):
// patches/src/main/kotlin/app/morphe/patches/threads/misc/sharelinks/SanitizeSharingLinksPatch.kt
// and extensions/threads/src/main/java/app/morphe/extension/hushthreads/misc/LinkCleaner.java
// (runtime-hook port: the build-time injections around link reads become framework exit hooks and
// one string fingerprint for the permalink parser).
//
// HushThreads injects LinkCleaner.sanitizeShared where Threads reads a post link out of the
// server's answer, and rebuilds short /share/ links from the post it was sharing. An Xposed hook
// cannot follow share coroutines' registers, so this port cleans the same links at the exits they
// leave the app through: the permalink parser (the one unsafeParseFromJson holding "permalink" and
// "XDTPermalinkResponse", verified on 450.0.0.51.78 as X.7EZ), every clipboard write, every share
// chooser and every activity start. The short /share/ -> post link rebuild is not ported: it needs
// the post at hand at each link read, which only the build-time register analysis could carry.
package io.github.nexalloy.revanced.threads

import android.content.ClipData
import android.content.Intent
import android.content.IntentSender
import app.morphe.extension.shared.Logger
import de.robv.android.xposed.XposedHelpers
import io.github.nexalloy.PatchExecutor
import io.github.nexalloy.hookMethod
import io.github.nexalloy.morphe.findMethodDirect
import io.github.nexalloy.morphe.strings
import io.github.nexalloy.patch
import java.lang.reflect.Field
import java.util.concurrent.ConcurrentHashMap
import java.lang.reflect.Method
import java.lang.reflect.Modifier

/**
 * Takes Threads' tracking tags (xmt, slof on Threads' and Instagram's own links; igsh, igshid,
 * igsi, fbclid on any host) off the links you copy or share. The links still open the same post.
 *
 * Runtime translation of the build-time patch, which injected a call to the extension's
 * LinkCleaner at every place Threads reads a post link it hands out:
 *  - the copy-link permalink is cleaned where the parser stores it (the one unsafeParseFromJson
 *    holding "permalink" and "XDTPermalinkResponse"; its model's String fields are rewritten
 *    after the parse), and
 *  - clipboard writes (setPrimaryClip / setText), share sheets (Intent.createChooser) and
 *    direct shares / message bodies (every activity start funnels through
 *    Instrumentation.execStartActivity) hook the framework methods themselves.
 * The short /share/ link swap for a post's own link is not ported (degradation, see header).
 */
val ThreadsSanitizeSharingLinks = patch(
    name = "Sanitize sharing links",
    description = "Removes tracking tags from the links you copy or share from Threads. " +
        "The links still open the same post.",
    use = false,
) {
    hookFailClosed("clipboard") { installClipboardHooks() }
    hookFailClosed("share sheets") { installChooserHooks() }
    hookFailClosed("activity starts") { installActivityStartHooks() }
    hookFailClosed("permalink parser") { installPermalinkParserHook() }
}

// --- string fingerprint (verified against Threads 450.0.0.51.78; string literals and a kept
// --- method name, not obfuscated names, so resolution failure is the only guard needed) ---

/** X.7EZ->unsafeParseFromJson on 450: the copy-link answer parser, holding the permalink model. */
private val threadsPermalinkParser = findMethodDirect {
    findMethod {
        matcher {
            name("unsafeParseFromJson")
            strings("permalink", "XDTPermalinkResponse")
            returnType("java.lang.Object")
        }
    }.single()
}

/** [block] runs, and anything it throws only skips that exit, logged, never the host. */
private fun PatchExecutor.hookFailClosed(exit: String, block: PatchExecutor.() -> Unit) {
    runCatching(block).onFailure { t ->
        Logger.printException({ "GhostSew Threads sanitize: $exit hook skipped" }, t)
    }
}

/** Every clipboard write: the clip's Threads links cleaned on its way to the system. */
private fun PatchExecutor.installClipboardHooks() {
    val clipboardClass = Class.forName("android.content.ClipboardManager")
    hookConcreteMethod(clipboardClass, "setPrimaryClip", ClipData::class.java) { method ->
        method.hookMethod {
            before { param ->
                val clip = param.args[0] as? ClipData ?: return@before
                val cleaned = ThreadsSanitizeLinksCleaner.sanitizedClip(clip) ?: return@before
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
                val cleaned = ThreadsSanitizeLinksCleaner.sanitizedText(text) ?: return@before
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
                    param.args[0] = ThreadsSanitizeLinksCleaner.sanitizedShare(target)
                }
            }
    }
}

/**
 * Every activity start: a share sent straight to one app carries its links in ACTION_SEND's text,
 * and a text message carries them in the sms_body extra. All activity starts funnel through
 * Instrumentation.execStartActivity, whichever Context or Activity Threads called, so each
 * overload's Intent parameter is cleaned in place.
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
                param.args[intentIndex] = ThreadsSanitizeLinksCleaner.sanitizedStart(intent)
            }
        }
    }
}

/**
 * The link a post's copy-link answer carries: the parser's model holds it in a String field, so
 * every Threads link in the built model is cleaned after the parse. Non-link fields keep their
 * values; a model this can't read goes out as it was built.
 */
private fun PatchExecutor.installPermalinkParserHook() {
    val parser = ::threadsPermalinkParser.memberOrNull
        ?: throw NoSuchMethodException("permalink parser not found")
    val fieldsByType = ConcurrentHashMap<Class<*>, List<Field>>()
    parser.hookMethod {
        after { param ->
            val model = param.result ?: return@after
            val fields = fieldsByType.computeIfAbsent(model.javaClass) { type ->
                generateSequence(type) { it.superclass }
                    .flatMap { it.declaredFields.asSequence() }
                    .filter { it.type == String::class.java && !Modifier.isStatic(it.modifiers) }
                    .filter { runCatching { it.isAccessible = true }.isSuccess }
                    .toList()
            }
            for (field in fields) {
                runCatching {
                    val value = field.get(model) as? String ?: return@runCatching
                    val cleaned = ThreadsSanitizeLinksCleaner.sanitizeShared(value) ?: return@runCatching
                    if (cleaned != value) field.set(model, cleaned)
                }
            }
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
