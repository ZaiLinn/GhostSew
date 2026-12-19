package io.github.nexalloy.revanced.twitch

import io.github.nexalloy.patch
import android.content.Context
import android.os.SystemClock
import android.text.format.DateUtils
import io.github.nexalloy.hookMethod
import kotlin.math.roundToLong

private const val TWITCH_INFO = "#EXT-X-TWITCH-INFO:"
private const val MAX_TRACKED_STREAMS = 16
private val playlistAttributes = Regex("""(?:^|,)\s*([^=,]+)=("[^"]*"|[^,]*)""")

internal val TwitchShowVideoStats = patch(
    "Show video stats", "Show native video diagnostics and live uptime when the playlist supplies it.",
    use = false, prewarmDexKit = false,
    supportedVersions = setOf(TWITCH_322),
) {
    val gate = classLoader.loadClass("ja80").getDeclaredMethod("a")
    val playlist = classLoader.loadClass("hdy").getDeclaredMethod("v", String::class.java)
    val bindRows = classLoader.loadClass("a950").getDeclaredMethod("z", List::class.java)
    val row = classLoader.loadClass("ka80")
    val newRow = row.getDeclaredConstructor(String::class.java, String::class.java)
    val label = row.getDeclaredField("a").apply { isAccessible = true }
    val value = row.getDeclaredField("b").apply { isAccessible = true }
    val item = classLoader.loadClass("wc9")
    val newItem = item.getDeclaredConstructor(Any::class.java, Context::class.java, Int::class.javaPrimitiveType)
    val itemSuper = checkNotNull(item.superclass)
    val itemData = itemSuper.getDeclaredField("b").apply { isAccessible = true }
    val itemContext = itemSuper.getDeclaredField("a").apply { isAccessible = true }
    val starts = LinkedHashMap<String, Long>()
    val uptimeLabel = if (appContext.resources.configuration.locales[0].language == "zh") "开播时长" else "Uptime"

    gate.hookMethod { before { param -> param.result = true } }
    // Same playlist metadata and Serving ID association as Lurk's TwitchStats.
    playlist.hookMethod {
        after { param ->
            if (param.hasThrowable()) return@after
            val body = param.args[0] as? String ?: return@after
            val line = body.lineSequence().firstOrNull { it.startsWith(TWITCH_INFO) } ?: return@after
            val attributes = playlistAttributes.findAll(line.removePrefix(TWITCH_INFO))
                .associate { it.groupValues[1].trim() to it.groupValues[2].trim().trim('"') }
            val servingId = attributes["SERVING-ID"]?.takeIf(String::isNotEmpty) ?: return@after
            val seconds = attributes["STREAM-TIME"]?.toDoubleOrNull() ?: return@after
            if (seconds !in 0.0..2_592_000.0) return@after
            synchronized(starts) {
                val previous = starts.remove(servingId)
                starts[servingId] = previous ?: SystemClock.elapsedRealtime() - (seconds * 1000).roundToLong()
                if (starts.size > MAX_TRACKED_STREAMS) {
                    val entries = starts.entries.iterator()
                    entries.next()
                    entries.remove()
                }
            }
        }
    }

    bindRows.hookMethod {
        before { param ->
            val rows = param.args[0] as? List<*> ?: return@before
            val servingRow = rows.firstOrNull { entry ->
                if (!item.isInstance(entry)) return@firstOrNull false
                val data = itemData.get(entry)
                row.isInstance(data) && label.get(data) == "Serving ID"
            } ?: return@before
            val servingId = value.get(itemData.get(servingRow)) as? String ?: return@before
            val start = synchronized(starts) { starts[servingId] } ?: return@before
            val uptime = DateUtils.formatElapsedTime((SystemClock.elapsedRealtime() - start).coerceAtLeast(0) / 1000)
            val added = newItem.newInstance(newRow.newInstance(uptimeLabel, uptime), itemContext.get(servingRow), 14)
            param.args[0] = rows + added
        }
    }
}
