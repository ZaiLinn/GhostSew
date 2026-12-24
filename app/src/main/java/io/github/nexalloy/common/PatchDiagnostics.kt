package io.github.nexalloy.common

import android.content.Context
import android.net.Uri
import com.google.gson.Gson
import de.robv.android.xposed.XposedBridge
import io.github.nexalloy.BuildConfig
import java.util.Collections
import java.util.IdentityHashMap
import java.util.concurrent.atomic.AtomicBoolean

data class PatchFailureSummary(
    val patchName: String,
    val error: String,
)

data class PatchTimingSummary(
    val patchName: String,
    val durationMs: Long,
)

/** An optional capability the running host version does not have, so the patch skipped it. */
data class SkippedCapabilitySummary(
    val patchName: String,
    val feature: String,
    val reason: String,
)

/** Sanitized summary of an uncaught runtime crash whose stack implicates GhostSew or Morphe extension code. */
data class RuntimeCrashSummary(
    val packageName: String,
    val hostVersion: String,
    val moduleVersion: String,
    val exceptionType: String,
    val message: String,
    val threadName: String,
    val frames: List<String> = emptyList(),
    val timestampMs: Long = System.currentTimeMillis(),
) {
    fun toJson(): String = gson.toJson(this)

    fun shortLabel(): String = exceptionType.substringAfterLast('.').ifBlank { exceptionType }

    companion object {
        private val gson = Gson()
        private const val MAX_JSON_LENGTH = 8192

        fun fromJson(raw: String?): RuntimeCrashSummary? {
            if (raw.isNullOrBlank() || raw.length > MAX_JSON_LENGTH) return null
            return runCatching {
                val parsed = gson.fromJson(raw, RuntimeCrashSummary::class.java) ?: return null
                val packageName: String? = parsed.packageName
                val exceptionType: String? = parsed.exceptionType
                val frames: List<String>? = parsed.frames
                if (packageName.isNullOrBlank() || exceptionType.isNullOrBlank()) return null
                parsed.copy(
                    hostVersion = sanitizeDiagnosticMessage(parsed.hostVersion).ifBlank { "unknown" },
                    moduleVersion = sanitizeDiagnosticMessage(parsed.moduleVersion).ifBlank { "unknown" },
                    exceptionType = sanitizeDiagnosticMessage(exceptionType, maxLength = 120),
                    message = sanitizeDiagnosticMessage(parsed.message, maxLength = 200),
                    threadName = sanitizeDiagnosticMessage(parsed.threadName, maxLength = 60).ifBlank { "unknown" },
                    frames = frames.orEmpty().take(10).mapNotNull { frame ->
                        sanitizeDiagnosticMessage(frame, maxLength = 180).ifBlank { null }
                    },
                )
            }.getOrNull()
        }
    }
}

/** Sanitized summary of a non-fatal runtime exception thrown inside a hook callback. */
data class RuntimeHookErrorSummary(
    val exceptionType: String,
    val message: String,
    val frame: String,
    val count: Int = 1,
    val timestampMs: Long = System.currentTimeMillis(),
) {
    fun shortLabel(): String = exceptionType.substringAfterLast('.').ifBlank { exceptionType }
}

/** IPC envelope carrying deduplicated runtime hook errors from a hooked host process. */
data class RuntimeHookErrorsPayload(
    val packageName: String,
    val hostVersion: String,
    val moduleVersion: String,
    val errors: List<RuntimeHookErrorSummary> = emptyList(),
    val timestampMs: Long = System.currentTimeMillis(),
) {
    fun toJson(): String = gson.toJson(this)

    companion object {
        private val gson = Gson()
        private const val MAX_JSON_LENGTH = 8192
        internal const val MAX_ERRORS = 8

        fun fromJson(raw: String?): RuntimeHookErrorsPayload? {
            if (raw.isNullOrBlank() || raw.length > MAX_JSON_LENGTH) return null
            return runCatching {
                val parsed = gson.fromJson(raw, RuntimeHookErrorsPayload::class.java) ?: return null
                val packageName: String? = parsed.packageName
                val errors: List<RuntimeHookErrorSummary>? = parsed.errors
                if (packageName.isNullOrBlank()) return null
                val sanitizedErrors = errors.orEmpty().take(MAX_ERRORS).mapNotNull { entry ->
                    val type = sanitizeDiagnosticMessage(entry.exceptionType, maxLength = 120)
                    if (type.isBlank()) return@mapNotNull null
                    RuntimeHookErrorSummary(
                        exceptionType = type,
                        message = sanitizeDiagnosticMessage(entry.message, maxLength = 160),
                        frame = sanitizeDiagnosticMessage(entry.frame, maxLength = 180),
                        count = entry.count.coerceAtLeast(1),
                        timestampMs = entry.timestampMs,
                    )
                }
                if (sanitizedErrors.isEmpty()) return null
                parsed.copy(
                    hostVersion = sanitizeDiagnosticMessage(parsed.hostVersion).ifBlank { "unknown" },
                    moduleVersion = sanitizeDiagnosticMessage(parsed.moduleVersion).ifBlank { "unknown" },
                    errors = sanitizedErrors,
                )
            }.getOrNull()
        }
    }
}

data class PatchLoadDiagnostics(
    val packageName: String,
    val hostVersion: String,
    val moduleVersion: String,
    val coldStart: Boolean,
    val totalMs: Long,
    val appliedCount: Int,
    val failedPatches: List<PatchFailureSummary> = emptyList(),
    val slowestPatches: List<PatchTimingSummary> = emptyList(),
    val skippedCapabilities: List<SkippedCapabilitySummary> = emptyList(),
    val timestampMs: Long = System.currentTimeMillis(),
    val lastCrash: RuntimeCrashSummary? = null,
    val runtimeErrors: List<RuntimeHookErrorSummary> = emptyList(),
) {
    val hasErrors: Boolean
        get() = failedPatches.isNotEmpty() || lastCrash != null || runtimeErrors.isNotEmpty()

    fun toJson(): String = gson.toJson(this)

    fun toCopyableReport(): String = buildString {
        appendLine("GhostSew Diagnostics")
        appendLine("Package: $packageName")
        appendLine("Host version: $hostVersion")
        appendLine("Module version: $moduleVersion")
        appendLine("Start mode: ${if (coldStart) "cold" else "warm"} (${totalMs}ms)")
        appendLine("Patches: $appliedCount applied, ${failedPatches.size} failed")
        if (lastCrash != null) {
            appendLine("Last module crash:")
            val detail = if (lastCrash.message.isNotBlank()) {
                "${lastCrash.exceptionType}: ${lastCrash.message}"
            } else {
                lastCrash.exceptionType
            }
            appendLine("  - $detail")
            appendLine(
                "  - Thread: ${lastCrash.threadName} (host v${lastCrash.hostVersion}, GhostSew v${lastCrash.moduleVersion})"
            )
            lastCrash.frames.forEach { frame ->
                appendLine("    at $frame")
            }
        }
        if (runtimeErrors.isNotEmpty()) {
            appendLine("Runtime hook errors:")
            runtimeErrors.forEach { err ->
                val countSuffix = if (err.count > 1) " (×${err.count})" else ""
                val detail = if (err.message.isNotBlank()) "${err.exceptionType}: ${err.message}" else err.exceptionType
                appendLine("  - $detail$countSuffix")
                if (err.frame.isNotBlank()) {
                    appendLine("    at ${err.frame}")
                }
            }
        }
        if (failedPatches.isNotEmpty()) {
            appendLine("Failures:")
            failedPatches.forEach { failure ->
                appendLine("  - ${failure.patchName}: ${sanitizeDiagnosticMessage(failure.error)}")
            }
        }
        if (skippedCapabilities.isNotEmpty()) {
            appendLine("Unavailable on this host version:")
            skippedCapabilities.forEach { skipped ->
                appendLine(
                    "  - ${skipped.patchName} › ${skipped.feature}: ${sanitizeDiagnosticMessage(skipped.reason)}"
                )
            }
        }
        if (slowestPatches.isNotEmpty()) {
            appendLine("Slowest:")
            slowestPatches.forEach { timing ->
                appendLine("  - ${timing.patchName}: ${timing.durationMs}ms")
            }
        }
    }.trimEnd()

    companion object {
        private val gson = Gson()
        private const val MAX_JSON_LENGTH = 8192

        fun fromJson(raw: String?): PatchLoadDiagnostics? {
            if (raw.isNullOrBlank() || raw.length > MAX_JSON_LENGTH) return null
            return runCatching {
                val parsed = gson.fromJson(raw, PatchLoadDiagnostics::class.java) ?: return null
                // Gson can deserialize missing JSON fields as null even into non-null Kotlin properties.
                val packageName: String? = parsed.packageName
                val failed: List<PatchFailureSummary>? = parsed.failedPatches
                val slowest: List<PatchTimingSummary>? = parsed.slowestPatches
                val skipped: List<SkippedCapabilitySummary>? = parsed.skippedCapabilities
                val runtimeErrors: List<RuntimeHookErrorSummary>? = parsed.runtimeErrors
                if (packageName.isNullOrBlank()) return null
                parsed.copy(
                    hostVersion = sanitizeDiagnosticMessage(parsed.hostVersion).ifBlank { "unknown" },
                    moduleVersion = sanitizeDiagnosticMessage(parsed.moduleVersion).ifBlank { "unknown" },
                    failedPatches = failed.orEmpty().take(20).map {
                        PatchFailureSummary(
                            patchName = sanitizeDiagnosticMessage(it.patchName),
                            error = sanitizeDiagnosticMessage(it.error),
                        )
                    },
                    slowestPatches = slowest.orEmpty().take(5).map {
                        PatchTimingSummary(
                            patchName = sanitizeDiagnosticMessage(it.patchName),
                            durationMs = it.durationMs.coerceAtLeast(0L),
                        )
                    },
                    skippedCapabilities = skipped.orEmpty().take(20).map {
                        SkippedCapabilitySummary(
                            patchName = sanitizeDiagnosticMessage(it.patchName),
                            feature = sanitizeDiagnosticMessage(it.feature),
                            reason = sanitizeDiagnosticMessage(it.reason),
                        )
                    },
                    runtimeErrors = runtimeErrors.orEmpty().take(RuntimeHookErrorsPayload.MAX_ERRORS).mapNotNull { entry ->
                        val type = sanitizeDiagnosticMessage(entry.exceptionType, maxLength = 120)
                        if (type.isBlank()) return@mapNotNull null
                        RuntimeHookErrorSummary(
                            exceptionType = type,
                            message = sanitizeDiagnosticMessage(entry.message, maxLength = 160),
                            frame = sanitizeDiagnosticMessage(entry.frame, maxLength = 180),
                            count = entry.count.coerceAtLeast(1),
                            timestampMs = entry.timestampMs,
                        )
                    },
                )
            }.getOrNull()
        }
    }
}

private val SENSITIVE_KV_REGEX = Regex(
    """(?i)(authorization|cookie|x-wmf-uuid|visitor[-_]?id|access[-_]?token|session[-_]?id)\s*[:=]\s*(?:bearer\s+)?[^\s,;"']+""",
)
private val WHITESPACE_REGEX = Regex("""\s+""")

internal fun sanitizeDiagnosticMessage(raw: String?, maxLength: Int = 120): String {
    if (raw.isNullOrBlank()) return ""
    val redacted = SENSITIVE_KV_REGEX.replace(raw) { "${it.groupValues[1]}=<redacted>" }
    val normalized = WHITESPACE_REGEX.replace(redacted, " ").trim()
    return if (normalized.length <= maxLength) normalized else normalized.take(maxLength - 1) + "…"
}

object PatchLoadDiagnosticsStore {
    internal const val PREFS_NAME = "nexalloy_diagnostics"
    internal const val METHOD_RECORD = "record_diagnostics"
    internal const val METHOD_RECORD_CRASH = "record_runtime_crash"
    internal const val METHOD_RECORD_HOOK_ERRORS = "record_hook_errors"
    private const val CRASH_KEY_PREFIX = "crash:"
    private const val HOOK_ERRORS_KEY_PREFIX = "hook_errors:"
    internal val AUTHORITY: String = "${BuildConfig.APPLICATION_ID}.diagnostics"
    internal val URI: Uri = Uri.parse("content://$AUTHORITY")

    fun write(context: Context, diagnostics: PatchLoadDiagnostics) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(
                diagnostics.packageName,
                diagnostics.copy(lastCrash = null, runtimeErrors = emptyList()).toJson(),
            )
            .apply()
    }

    fun writeCrash(context: Context, crash: RuntimeCrashSummary) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(CRASH_KEY_PREFIX + crash.packageName, crash.toJson())
            .apply()
    }

    fun writeHookErrors(context: Context, payload: RuntimeHookErrorsPayload) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(HOOK_ERRORS_KEY_PREFIX + payload.packageName, payload.toJson())
            .apply()
    }

    fun readCrash(context: Context, packageName: String): RuntimeCrashSummary? {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(CRASH_KEY_PREFIX + packageName, null)
        return RuntimeCrashSummary.fromJson(raw)
    }

    fun read(context: Context, packageName: String): PatchLoadDiagnostics? {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val load = PatchLoadDiagnostics.fromJson(prefs.getString(packageName, null))
        val crash = RuntimeCrashSummary.fromJson(prefs.getString(CRASH_KEY_PREFIX + packageName, null))
        val hookErrorsPayload = RuntimeHookErrorsPayload.fromJson(
            prefs.getString(HOOK_ERRORS_KEY_PREFIX + packageName, null),
        )
        val hookErrors = hookErrorsPayload?.errors.orEmpty()
        return when {
            load != null -> load.copy(lastCrash = crash, runtimeErrors = hookErrors)
            crash != null -> PatchLoadDiagnostics(
                packageName = crash.packageName,
                hostVersion = crash.hostVersion,
                moduleVersion = crash.moduleVersion,
                coldStart = false,
                totalMs = 0L,
                appliedCount = 0,
                timestampMs = crash.timestampMs,
                lastCrash = crash,
                runtimeErrors = hookErrors,
            )
            hookErrorsPayload != null -> PatchLoadDiagnostics(
                packageName = hookErrorsPayload.packageName,
                hostVersion = hookErrorsPayload.hostVersion,
                moduleVersion = hookErrorsPayload.moduleVersion,
                coldStart = false,
                totalMs = 0L,
                appliedCount = 0,
                timestampMs = hookErrorsPayload.timestampMs,
                runtimeErrors = hookErrors,
            )
            else -> null
        }
    }

    fun clear(context: Context, packageName: String) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .remove(packageName)
            .remove(CRASH_KEY_PREFIX + packageName)
            .remove(HOOK_ERRORS_KEY_PREFIX + packageName)
            .apply()
    }

    /** Push a sanitized snapshot from a hooked host process without blocking host startup. */
    fun recordFromHostAsync(hostContext: Context, diagnostics: PatchLoadDiagnostics) {
        val payload = diagnostics.toJson()
        val resolver = (hostContext.applicationContext ?: hostContext).contentResolver
        Thread({
            runCatching {
                resolver.call(URI, METHOD_RECORD, payload, null)
            }
        }, "NexAlloy-Diagnostics").apply {
            isDaemon = true
            start()
        }
    }

    /** Push deduplicated non-fatal hook errors asynchronously without blocking the hooked call. */
    fun recordHookErrorsFromHostAsync(hostContext: Context, payload: RuntimeHookErrorsPayload) {
        val raw = payload.toJson()
        val resolver = (hostContext.applicationContext ?: hostContext).contentResolver
        Thread({
            runCatching {
                resolver.call(URI, METHOD_RECORD_HOOK_ERRORS, raw, null)
            }
        }, "NexAlloy-HookErrorDiagnostics").apply {
            isDaemon = true
            start()
        }
    }

    /**
     * Push a sanitized runtime crash summary before the dying host process exits.
     * Bounded join keeps Binder IPC reliable without ever hanging the crash path.
     */
    fun recordCrashFromHost(
        hostContext: Context,
        crash: RuntimeCrashSummary,
        timeoutMs: Long = 400L,
    ) {
        val payload = crash.toJson()
        val resolver = (hostContext.applicationContext ?: hostContext).contentResolver
        val worker = Thread({
            runCatching {
                resolver.call(URI, METHOD_RECORD_CRASH, payload, null)
            }
        }, "NexAlloy-CrashDiagnostics").apply {
            isDaemon = true
            start()
        }
        runCatching { worker.join(timeoutMs) }
    }
}

private val MODULE_FRAME_PREFIXES = listOf(
    "io.github.nexalloy.",
    "app.morphe.extension.",
)

private const val MAX_CAUSE_DEPTH = 8
private const val MAX_TOP_FRAMES = 3
private const val MAX_CAPTURED_FRAMES = 8

internal fun isModuleStackFrame(className: String): Boolean =
    MODULE_FRAME_PREFIXES.any { className.startsWith(it) }

/**
 * Extracts a sanitized [RuntimeCrashSummary] if [throwable] (or any cause/suppressed exception)
 * implicates GhostSew or Morphe extension code. Returns `null` for unrelated host crashes.
 */
internal fun extractModuleCrashSummary(
    throwable: Throwable,
    packageName: String,
    hostVersion: String,
    moduleVersion: String,
    threadName: String,
    timestampMs: Long = System.currentTimeMillis(),
): RuntimeCrashSummary? {
    val chain = ArrayList<Throwable>(4)
    val visited = Collections.newSetFromMap(IdentityHashMap<Throwable, Boolean>())
    var current: Throwable? = throwable
    while (current != null && chain.size < MAX_CAUSE_DEPTH && visited.add(current)) {
        chain.add(current)
        current = current.cause
    }
    val allThrowables = ArrayList<Throwable>(chain.size + 2)
    allThrowables.addAll(chain)
    for (entry in chain) {
        for (suppressed in entry.suppressed) {
            if (visited.add(suppressed) && allThrowables.size < MAX_CAUSE_DEPTH * 2) {
                allThrowables.add(suppressed)
            }
        }
    }

    val hasModuleFrame = allThrowables.any { ex ->
        ex.stackTrace.any { frame -> isModuleStackFrame(frame.className) }
    }
    if (!hasModuleFrame) return null

    val rootCause = chain.last()
    val frames = LinkedHashSet<String>(MAX_CAPTURED_FRAMES)
    for (frame in rootCause.stackTrace.take(MAX_TOP_FRAMES)) {
        frames.add(sanitizeDiagnosticMessage(frame.toString(), maxLength = 180))
    }
    for (ex in allThrowables) {
        for (frame in ex.stackTrace) {
            if (frames.size >= MAX_CAPTURED_FRAMES) break
            if (isModuleStackFrame(frame.className)) {
                frames.add(sanitizeDiagnosticMessage(frame.toString(), maxLength = 180))
            }
        }
        if (frames.size >= MAX_CAPTURED_FRAMES) break
    }

    val message = rootCause.message?.takeIf { it.isNotBlank() }
        ?: throwable.message?.takeIf { it.isNotBlank() }
        ?: ""
    return RuntimeCrashSummary(
        packageName = packageName,
        hostVersion = sanitizeDiagnosticMessage(hostVersion).ifBlank { "unknown" },
        moduleVersion = sanitizeDiagnosticMessage(moduleVersion).ifBlank { "unknown" },
        exceptionType = sanitizeDiagnosticMessage(rootCause.javaClass.name, maxLength = 120),
        message = sanitizeDiagnosticMessage(message, maxLength = 200),
        threadName = sanitizeDiagnosticMessage(threadName, maxLength = 60).ifBlank { "unknown" },
        frames = frames.toList(),
        timestampMs = timestampMs,
    )
}

/**
 * Extracts a compact, sanitized [RuntimeHookErrorSummary] for an exception thrown inside a
 * `hookMethod` or `scopedHook` callback.
 */
internal fun extractHookErrorSummary(
    throwable: Throwable,
    timestampMs: Long = System.currentTimeMillis(),
): RuntimeHookErrorSummary {
    val visited = Collections.newSetFromMap(IdentityHashMap<Throwable, Boolean>())
    var root: Throwable = throwable
    var depth = 0
    while (root.cause != null && depth < MAX_CAUSE_DEPTH && visited.add(root)) {
        root = root.cause!!
        depth++
    }
    val moduleFrame = root.stackTrace.firstOrNull { isModuleStackFrame(it.className) }
        ?: throwable.stackTrace.firstOrNull { isModuleStackFrame(it.className) }
        ?: root.stackTrace.firstOrNull()
    val message = root.message?.takeIf { it.isNotBlank() }
        ?: throwable.message?.takeIf { it.isNotBlank() }
        ?: ""
    return RuntimeHookErrorSummary(
        exceptionType = sanitizeDiagnosticMessage(root.javaClass.name, maxLength = 120),
        message = sanitizeDiagnosticMessage(message, maxLength = 160),
        frame = sanitizeDiagnosticMessage(moduleFrame?.toString(), maxLength = 180),
        count = 1,
        timestampMs = timestampMs,
    )
}

/**
 * In-process deduplicating buffer for non-fatal hook callback exceptions.
 * Emits a snapshot at most once per unique `(exceptionType, frame)` signature, plus
 * power-of-two count milestones (2, 10, 50) so noisy hot hooks never spam Binder IPC.
 */
internal class RuntimeHookErrorRecorder(
    private val packageName: String,
    private val hostVersion: String,
    private val moduleVersion: String,
    private val maxEntries: Int = RuntimeHookErrorsPayload.MAX_ERRORS,
    private val onFlush: (RuntimeHookErrorsPayload) -> Unit,
) {
    private val entries = LinkedHashMap<String, RuntimeHookErrorSummary>()

    fun record(throwable: Throwable, timestampMs: Long = System.currentTimeMillis()): Boolean {
        val summary = extractHookErrorSummary(throwable, timestampMs)
        val key = "${summary.exceptionType}|${summary.frame}"
        val snapshot: RuntimeHookErrorsPayload? = synchronized(entries) {
            val existing = entries[key]
            val shouldFlush = if (existing != null) {
                val updatedCount = existing.count + 1
                entries[key] = existing.copy(count = updatedCount, timestampMs = timestampMs)
                updatedCount == 2 || updatedCount == 10 || updatedCount == 50
            } else {
                if (entries.size >= maxEntries) return@synchronized null
                entries[key] = summary
                true
            }
            if (!shouldFlush) return@synchronized null
            RuntimeHookErrorsPayload(
                packageName = packageName,
                hostVersion = hostVersion,
                moduleVersion = moduleVersion,
                errors = entries.values.toList(),
                timestampMs = timestampMs,
            )
        }
        if (snapshot != null) {
            runCatching { onFlush(snapshot) }
            return true
        }
        return false
    }
}

/**
 * Installs a single process-wide [Thread.UncaughtExceptionHandler] wrapper inside hooked host
 * processes to capture GhostSew-attributable runtime crashes into [DiagnosticsProvider] before
 * forwarding to the host's original crash handler, and also tracks deduplicated non-fatal
 * exceptions thrown from `hookMethod` / `scopedHook` callbacks.
 */
object RuntimeCrashReporter {
    private val installed = AtomicBoolean(false)
    private val handling = AtomicBoolean(false)

    @Volatile
    private var hookErrorRecorder: RuntimeHookErrorRecorder? = null

    fun install(
        hostContext: Context,
        packageName: String,
        hostVersion: String,
        moduleVersion: String,
    ) {
        if (!installed.compareAndSet(false, true)) return
        val appContext = hostContext.applicationContext ?: hostContext
        hookErrorRecorder = RuntimeHookErrorRecorder(
            packageName = packageName,
            hostVersion = hostVersion,
            moduleVersion = moduleVersion,
        ) { payload ->
            PatchLoadDiagnosticsStore.recordHookErrorsFromHostAsync(appContext, payload)
        }
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            handleUncaught(
                thread = thread,
                throwable = throwable,
                packageName = packageName,
                hostVersion = hostVersion,
                moduleVersion = moduleVersion,
                previous = previous,
                record = { crash ->
                    runCatching {
                        XposedBridge.log(
                            "NexAlloy $packageName runtime crash: ${crash.exceptionType}: ${crash.message}"
                        )
                    }
                    PatchLoadDiagnosticsStore.recordCrashFromHost(appContext, crash)
                },
            )
        }
    }

    /** Records a non-fatal exception thrown by a `hookMethod` or `scopedHook` callback. */
    fun reportHookError(throwable: Throwable) {
        val recorder = hookErrorRecorder ?: return
        runCatching { recorder.record(throwable) }
    }

    internal fun handleUncaught(
        thread: Thread,
        throwable: Throwable,
        packageName: String,
        hostVersion: String,
        moduleVersion: String,
        previous: Thread.UncaughtExceptionHandler?,
        record: (RuntimeCrashSummary) -> Unit,
    ) {
        try {
            if (handling.compareAndSet(false, true)) {
                try {
                    val summary = extractModuleCrashSummary(
                        throwable = throwable,
                        packageName = packageName,
                        hostVersion = hostVersion,
                        moduleVersion = moduleVersion,
                        threadName = thread.name,
                    )
                    if (summary != null) {
                        runCatching { record(summary) }
                    }
                } finally {
                    handling.set(false)
                }
            }
        } finally {
            previous?.uncaughtException(thread, throwable)
        }
    }
}
