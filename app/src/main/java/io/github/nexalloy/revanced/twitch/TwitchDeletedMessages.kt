package io.github.nexalloy.revanced.twitch

import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.SpannedString
import android.text.style.StrikethroughSpan
import io.github.nexalloy.requireField
import io.github.nexalloy.requireHookable
import io.github.nexalloy.requireSignature
import io.github.nexalloy.PatchExecutor
import io.github.nexalloy.hookMethod

internal fun deletedBodyStart(line: CharSequence, nameEnd: Int): Int {
    if (nameEnd !in 0..line.length) return -1
    return if (line.startsWith(": ", nameEnd)) nameEnd + 2 else nameEnd
}

private class DeletedBody : StrikethroughSpan()

private fun marked(text: Spanned, start: Int, label: String): Spanned {
    if (start !in 0 until text.length || text.getSpans(start, text.length, DeletedBody::class.java).isNotEmpty()) return text
    val result = SpannableStringBuilder(text)
    result.setSpan(DeletedBody(), start, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    return SpannedString(result.append(" (").append(label).append(")"))
}

internal fun PatchExecutor.installDeletedLines() {
    val label = if (appContext.resources.configuration.locales[0].language == "zh") "已删除" else "Deleted"
    val nameSpan = classLoader.loadClass("ea7")
    val revealSpan = classLoader.loadClass("pgd")
    val original = revealSpan.declaredFields.single { it.type == SpannedString::class.java }
        .requireField(receiver = revealSpan).apply { isAccessible = true }
    val text = CharSequence::class.java
    val group = ::twitchChatGroupConstructor.constructor.requireSignature(text, text, text, text, text, Boolean::class.javaPrimitiveType)
    val formatter = ::twitchDeletedLine.method.requireHookable().requireSignature(
        String::class.java, SpannedString::class.java, android.content.Context::class.java,
        classLoader.loadClass("tv.twitch.android.core.mvp.viewdelegate.EventDispatcher"), Boolean::class.javaPrimitiveType,
        returns = Spanned::class.java,
    )

    // The native formatter replaces only the body when building an already deleted row.
    group.hookMethod {
        before { param ->
            val body = param.args[4] as? Spanned ?: return@before
            val reveal = body.getSpans(0, body.length, revealSpan).firstOrNull() ?: return@before
            val saved = original.get(reveal) as? Spanned ?: return@before
            param.args[4] = marked(saved, 0, label)
        }
    }
    // For an existing row Twitch passes the complete original line, including the name span.
    formatter.hookMethod {
        before { param ->
            val line = param.args[1] as? Spanned ?: return@before
            val sender = line.getSpans(0, line.length, nameSpan).firstOrNull() ?: return@before
            val start = deletedBodyStart(line, line.getSpanEnd(sender))
            if (start in 0 until line.length) param.result = marked(line, start, label)
        }
    }
}
