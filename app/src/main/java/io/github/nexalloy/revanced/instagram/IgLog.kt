package io.github.nexalloy.revanced.instagram

import app.morphe.extension.shared.Logger
import java.util.concurrent.ConcurrentHashMap

/**
 * Rate-limited warning logger for Instagram patches that never pops an error toast.
 *
 * [Logger.printException] shows a LENGTH_LONG toast whenever DEBUG_TOAST_ON_ERROR is enabled
 * (it defaults to enabled, and Instagram does not mount the Morphe debugging settings switch
 * to turn it off). A field shape drift in a feed or Reels hook would otherwise queue minutes
 * of toasts. This writes to the regular log buffer via [Logger.printInfo] instead, with a
 * per-key cooldown and bounded bookkeeping.
 */
internal object IgLog {
    private const val THROTTLE_MILLIS: Long = 60_000L
    private const val MAX_TRACKED_KEYS: Int = 256
    private const val MAX_MESSAGE_CHARS: Int = 300

    private val lastLoggedAt = ConcurrentHashMap<String, Long>()

    @Volatile
    internal var clock: () -> Long = { System.currentTimeMillis() }

    @Volatile
    internal var sink: (String, Exception?) -> Unit = { message, ex ->
        if (ex != null) Logger.printInfo({ message }, ex) else Logger.printInfo { message }
    }

    fun warn(message: String, error: Throwable? = null, key: String = message.take(64)) {
        val now = clock()
        val previous = lastLoggedAt[key]
        if (previous != null && now >= previous && now - previous < THROTTLE_MILLIS) return
        if (previous == null && lastLoggedAt.size >= MAX_TRACKED_KEYS) {
            lastLoggedAt.clear()
        }
        lastLoggedAt[key] = now

        val text = if (message.length > MAX_MESSAGE_CHARS) {
            message.take(MAX_MESSAGE_CHARS - 3) + "..."
        } else {
            message
        }
        val exception: Exception? = when (error) {
            null -> null
            is Exception -> error
            else -> RuntimeException(error).also { it.stackTrace = error.stackTrace }
        }
        runCatching { sink(text, exception) }
    }

    internal fun resetForTests() {
        lastLoggedAt.clear()
        clock = { System.currentTimeMillis() }
        sink = { message, ex ->
            if (ex != null) Logger.printInfo({ message }, ex) else Logger.printInfo { message }
        }
    }
}

/** Logs a non-fatal Instagram patch warning without showing a toast. */
internal fun igWarn(message: String, error: Throwable? = null, key: String = message.take(64)) {
    IgLog.warn(message, error, key)
}
