package io.github.nexalloy.activity

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import io.github.nexalloy.common.PatchLoadDiagnostics
import io.github.nexalloy.common.PatchLoadDiagnosticsStore
import io.github.nexalloy.common.RuntimeCrashSummary
import io.github.nexalloy.common.RuntimeHookErrorsPayload
import io.github.nexalloy.configurationsByPackage

/**
 * Write-only IPC endpoint that lets hooked host processes hand off sanitized last-load,
 * runtime crash, and runtime hook error summaries to the GhostSew module process. Rejects
 * callers outside [configurationsByPackage] and always keys records by OS-verified [getCallingPackage].
 */
class DiagnosticsProvider : ContentProvider() {
    override fun onCreate(): Boolean = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        val ctx = context ?: return null
        return handleDiagnosticsCall(ctx, callingPackage, method, arg)
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor? = null

    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?,
    ): Int = 0
}

/** Dispatch using only the caller package supplied by [DiagnosticsProvider.call]. */
internal fun handleDiagnosticsCall(
    ctx: Context,
    caller: String?,
    method: String,
    arg: String?,
): Bundle? {
    if (caller == null || caller !in configurationsByPackage) return null
    return when (method) {
        PatchLoadDiagnosticsStore.METHOD_RECORD -> {
            val parsed = PatchLoadDiagnostics.fromJson(arg) ?: return null
            PatchLoadDiagnosticsStore.write(ctx, parsed.copy(packageName = caller))
            Bundle.EMPTY
        }
        PatchLoadDiagnosticsStore.METHOD_RECORD_CRASH -> {
            val parsed = RuntimeCrashSummary.fromJson(arg) ?: return null
            PatchLoadDiagnosticsStore.writeCrash(ctx, parsed.copy(packageName = caller))
            Bundle.EMPTY
        }
        PatchLoadDiagnosticsStore.METHOD_RECORD_HOOK_ERRORS -> {
            val parsed = RuntimeHookErrorsPayload.fromJson(arg) ?: return null
            PatchLoadDiagnosticsStore.writeHookErrors(ctx, parsed.copy(packageName = caller))
            Bundle.EMPTY
        }
        else -> null
    }
}
