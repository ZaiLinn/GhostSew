package io.github.nexalloy.revanced.twitch

import io.github.nexalloy.PatchExecutor
import io.github.nexalloy.hookMethod
import io.github.nexalloy.requireHookable
import io.github.nexalloy.requireSignature
import io.github.nexalloy.patch
import java.io.File

internal const val TWITCH_DROPPED_FRAME_KEY = "nexalloyTwitchDroppedFrame"

internal fun PatchExecutor.chatMessageTarget() = ::twitchWebSocketTextMessage.method.requireHookable()
    .requireSignature(null, String::class.java, returns = Void.TYPE)

internal fun ircCommand(line: String): String? {
    val trimmed = line.removeSuffix("\r")
    if (trimmed.isEmpty()) return null
    var pos = 0
    if (trimmed[0] == '@') {
        pos = trimmed.indexOf(' ')
        if (pos < 0) return null
        while (pos < trimmed.length && trimmed[pos] == ' ') pos++
    }
    if (pos < trimmed.length && trimmed[pos] == ':') {
        pos = trimmed.indexOf(' ', pos)
        if (pos < 0) return null
        while (pos < trimmed.length && trimmed[pos] == ' ') pos++
    }
    if (pos >= trimmed.length) return null
    val end = trimmed.indexOf(' ', pos).let { if (it < 0) trimmed.length else it }
    return trimmed.substring(pos, end)
}

internal fun ircPrivmsgBody(line: String): String? {
    val trimmed = line.removeSuffix("\r")
    if (trimmed.isEmpty()) return null
    var pos = 0
    if (trimmed[0] == '@') {
        pos = trimmed.indexOf(' ')
        if (pos < 0) return null
        while (pos < trimmed.length && trimmed[pos] == ' ') pos++
    }
    if (pos < trimmed.length && trimmed[pos] == ':') {
        pos = trimmed.indexOf(' ', pos)
        if (pos < 0) return null
        while (pos < trimmed.length && trimmed[pos] == ' ') pos++
    }
    if (pos >= trimmed.length) return null
    val cmdEnd = trimmed.indexOf(' ', pos)
    if (cmdEnd < 0 || trimmed.substring(pos, cmdEnd) != "PRIVMSG") return null
    val bodySep = trimmed.indexOf(" :", cmdEnd)
    return if (bodySep < 0) null else trimmed.substring(bodySep + 2)
}

internal fun filterDeletedChatFrames(frame: String, detailed: Boolean = false): String? {
    if ("CLEARMSG" !in frame && "CLEARCHAT" !in frame) return frame
    val lines = frame.split('\n')
    val kept = lines.filter { line ->
        val cmd = ircCommand(line)
        when (cmd) {
            "CLEARMSG" -> detailed
            "CLEARCHAT" -> detailed && line.substringAfter("CLEARCHAT #", "").substringAfter(" :", "").isNotBlank()
            else -> true
        }
    }
    if (kept.all { it.isEmpty() || it == "\r" }) return null
    return kept.joinToString("\n")
}

internal fun stripChatBadges(frame: String): String {
    if ("PRIVMSG" !in frame || "badges=" !in frame) return frame
    return frame.split('\n').joinToString("\n") { line ->
        if (!line.startsWith('@') || ircCommand(line) != "PRIVMSG") return@joinToString line
        val end = line.indexOf(' ')
        if (end < 0) return@joinToString line
        val updated = line.substring(1, end).split(';').joinToString(";") { tag ->
            when {
                tag.startsWith("badges=") -> "badges="
                tag.startsWith("badge-info=") -> "badge-info="
                else -> tag
            }
        }
        "@$updated" + line.substring(end)
    }
}

private val defaultSpamCommands = setOf(
    "!drops", "!drop", "!raffle", "!giveaway", "!claim", "!ticket", "!join",
    "!enter", "!play", "!sr", "!song", "!songrequest", "!rank", "!lurk",
    "!points", "!watchtime", "!uptime", "!accountage", "!followage", "!commands",
    "!discord", "!socials", "!bet", "!gamble", "!roulette", "!slots",
)

internal fun isSpamChatBody(body: String, extraKeywords: List<String> = emptyList()): Boolean {
    val trimmed = body.trim()
    if (trimmed.isEmpty()) return false
    val firstWord = trimmed.substringBefore(' ').lowercase()
    if (firstWord in defaultSpamCommands) return true
    if (extraKeywords.isNotEmpty() && extraKeywords.any { it.isNotEmpty() && trimmed.contains(it, ignoreCase = true) }) {
        return true
    }
    val words = emoteWords.findAll(trimmed).map { it.value.lowercase() }.toList()
    if (words.size >= 8) {
        val maxCount = words.groupingBy { it }.eachCount().values.maxOrNull() ?: 0
        if (maxCount >= 8 && maxCount * 2 >= words.size) return true
    }
    return false
}

internal fun filterChatSpam(frame: String, extraKeywords: List<String> = emptyList()): String? {
    if ("PRIVMSG" !in frame) return frame
    val lines = frame.split('\n')
    var changed = false
    val kept = lines.filter { line ->
        val body = ircPrivmsgBody(line)
        if (body != null && isSpamChatBody(body, extraKeywords)) {
            changed = true
            false
        } else true
    }
    if (!changed) return frame
    if (kept.all { it.isEmpty() || it == "\r" }) return null
    return kept.joinToString("\n")
}

internal val TwitchShowDeletedMessages = patch(
    "Show deleted messages",
    "Keep deleted chat messages with a strikethrough and a status label. Preserve chat on full clears.",
    use = false, prewarmDexKit = false,
    supportedVersions = setOf(TWITCH_322),
) {
    val incoming = chatMessageTarget()
    installDeletedLines()
    incoming.hookMethod {
        before { param ->
            if (param.getObjectExtra(TWITCH_DROPPED_FRAME_KEY) == true) return@before
            val frame = param.args[1] as? String ?: return@before
            val filtered = filterDeletedChatFrames(frame, twitchDetailedDeletes)
            if (filtered == null) {
                param.setObjectExtra(TWITCH_DROPPED_FRAME_KEY, true)
                param.result = null
            } else {
                param.args[1] = filtered
            }
        }
    }
}

internal val TwitchHideChatBadges = patch(
    "Hide chat badges",
    "Strip subscriber, VIP, and other user badges from live chat messages.",
    use = false, prewarmDexKit = false,
) {
    chatMessageTarget().hookMethod {
        before { param ->
            if (param.getObjectExtra(TWITCH_DROPPED_FRAME_KEY) == true) return@before
            val frame = param.args[1] as? String ?: return@before
            param.args[1] = stripChatBadges(frame)
        }
    }
}

internal val TwitchFilterChatSpam = patch(
    "Filter chat spam",
    "Hide common bot commands (!drops, !raffle, etc.), repeated-word spam, and optional keywords from ghostsew-chat-filters.txt.",
    use = false, prewarmDexKit = false,
) {
    val filterFile = File(appContext.filesDir, "ghostsew-chat-filters.txt").let {
        if (it.isFile) it else File(appContext.filesDir, "nexalloy-chat-filters.txt")
    }
    val prefKeywords = getPatchString(TWITCH_PREF_SPAM_KEYWORDS, "")
        .split(',', '\n', '\r')
        .map(String::trim)
        .filter(String::isNotEmpty)
    val fileKeywords = runCatching {
        if (filterFile.isFile) filterFile.readLines().map(String::trim).filter(String::isNotEmpty) else emptyList()
    }.getOrDefault(emptyList())
    val customKeywords = (prefKeywords + fileKeywords).distinct()
    chatMessageTarget().hookMethod {
        before { param ->
            if (param.getObjectExtra(TWITCH_DROPPED_FRAME_KEY) == true) return@before
            val frame = param.args[1] as? String ?: return@before
            val filtered = filterChatSpam(frame, customKeywords)
            if (filtered == null) {
                param.setObjectExtra(TWITCH_DROPPED_FRAME_KEY, true)
                param.result = null
            } else {
                param.args[1] = filtered
            }
        }
    }
}
