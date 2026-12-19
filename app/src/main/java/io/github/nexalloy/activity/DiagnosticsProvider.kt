package io.github.nexalloy.activity

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import io.github.nexalloy.common.PatchLoadDiagnostics
import io.github.nexalloy.common.PatchLoadDiagnosticsStore
import io.github.nexalloy.configurationsByPackage

/**
 * Write-only IPC endpoint that lets hooked host processes hand off a sanitized last-load
 * summary to the NexAlloy module process. Rejects callers outside [configurationsByPackage]
 * and always keys the record by the OS-verified [getCallingPackage].
 */
class DiagnosticsProvider : ContentProvider() {
    override fun onCreate(): Boolean = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        if (method != PatchLoadDiagnosticsStore.METHOD_RECORD) return null
        val caller = callingPackage ?: return null
        if (caller !in configurationsByPackage) return null
        val ctx = context ?: return null
        val parsed = PatchLoadDiagnostics.fromJson(arg) ?: return null
        PatchLoadDiagnosticsStore.write(ctx, parsed.copy(packageName = caller))
        return Bundle.EMPTY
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
