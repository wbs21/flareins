package com.rrajath.grove.vault

import android.content.Context
import androidx.core.content.edit
import java.io.File

/** Small preference store for backup timestamps and the legacy merge-conflict batch. */
internal object VaultBackupPrefs {
    private const val PREFS = "flareins_backup"
    private const val KEY_LAST = "last_export_at"
    private const val KEY_CONFLICT_BATCH = "merge_conflict_batch"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun markExport(context: Context) {
        prefs(context).edit { putLong(KEY_LAST, System.currentTimeMillis()) }
    }

    fun lastExportAt(context: Context): Long = prefs(context).getLong(KEY_LAST, 0L)

    fun lastConflictBatch(context: Context): File? {
        val path = prefs(context).getString(KEY_CONFLICT_BATCH, null) ?: return null
        val file = File(path)
        return file.takeIf { it.isDirectory && File(it, "tasks").walkTopDown().any { f -> f.isFile } }
    }

    fun clearConflictBatch(context: Context) {
        prefs(context).edit { remove(KEY_CONFLICT_BATCH) }
    }

    fun conflictCount(batch: File?): Int =
        batch?.let { File(it, "tasks").walkTopDown().count { f -> f.isFile } } ?: 0
}
