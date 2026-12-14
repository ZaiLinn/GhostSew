package io.github.nexalloy.revanced.twitch

import io.github.nexalloy.FingerprintTestReport.Result
import java.nio.file.Path
import java.security.MessageDigest
import java.util.zip.ZipFile

// Read-only diagnostics. Matching bytes alone never authorizes edits on a new bundle.
internal fun inspectTwitchBundle(apk: Path, version: String): List<Result> = ZipFile(apk.toFile()).use { zip ->
    val entry = requireNotNull(zip.getEntry("assets/index.android.bundle")) { "Missing Hermes bundle" }
    val bytes = zip.getInputStream(entry).use { it.readBytes() }
    inspectHermesBytes(bytes, version)
}

internal fun inspectHermesBytes(bytes: ByteArray, version: String): List<Result> {
    val hash = MessageDigest.getInstance("SHA-256").digest(bytes).toHexString()
    val supported = version == TWITCH_322 && bytes.size == TWITCH_HERMES_SIZE && hash == TWITCH_HERMES_SHA256
    val bundle = Result("Bundle", if (supported) "matched" else "failed",
        listOf(hash), error = if (supported) null else "Unsupported Twitch version or bundle SHA-256")
    return listOf(bundle) + TwitchHermesFeature.entries.map { feature ->
        val edits = twitchHermesEdits.filter { it.feature == feature }
        val mismatches = edits.filter { edit ->
            val end = edit.offset + edit.original.length / 2
            end > bytes.size || bytes.toHexString(edit.offset, end) != edit.original
        }
        val offsets = edits.map { it.offset.toString() }
        when {
            edits.isEmpty() -> Result(feature.name, "failed", error = "No edits defined")
            mismatches.isNotEmpty() -> Result(feature.name, "failed", offsets,
                error = "Original bytes differ at " + mismatches.joinToString { it.offset.toString() })
            !supported -> Result(feature.name, "unvalidated", offsets, reason = "Bundle identity changed")
            else -> Result(feature.name, "matched", offsets)
        }
    }
}
