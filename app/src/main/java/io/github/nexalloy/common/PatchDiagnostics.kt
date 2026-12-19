package io.github.nexalloy.common

import android.content.Context
import android.net.Uri
import com.google.gson.Gson
import io.github.nexalloy.BuildConfig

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
) {
    fun toJson(): String = gson.toJson(this)

    fun toCopyableReport(): String = buildString {
        appendLine("NexAlloy Diagnostics")
        appendLine("Package: $packageName")
        appendLine("Host version: $hostVersion")
        appendLine("Module version: $moduleVersion")
        appendLine("Start mode: ${if (coldStart) "cold" else "warm"} (${totalMs}ms)")
        appendLine("Patches: $appliedCount applied, ${failedPatches.size} failed")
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
                )
            }.getOrNull()
        }
    }
}

private val SENSITIVE_KV_REGEX = Regex(
    """(?i)(authorization|cookie|x-wmf-uuid|visitor[-_]?id|access[-_]?token|session[-_]?id)\s*[:=]\s*[^\s,;"']+""",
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
    internal val AUTHORITY: String = "${BuildConfig.APPLICATION_ID}.diagnostics"
    internal val URI: Uri = Uri.parse("content://$AUTHORITY")

    fun write(context: Context, diagnostics: PatchLoadDiagnostics) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(diagnostics.packageName, diagnostics.toJson())
            .apply()
    }

    fun read(context: Context, packageName: String): PatchLoadDiagnostics? {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(packageName, null)
        return PatchLoadDiagnostics.fromJson(raw)
    }

    fun clear(context: Context, packageName: String) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .remove(packageName)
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
}
