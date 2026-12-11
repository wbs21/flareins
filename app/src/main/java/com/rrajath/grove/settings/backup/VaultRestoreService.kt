package com.rrajath.grove.settings.backup

import android.content.Context
import android.net.Uri
import com.flareins.engine.Engine
import com.rrajath.grove.coreorg.vault.VaultGate
import com.rrajath.grove.coreorg.vault.FileStore
import com.rrajath.grove.vault.VaultBackup
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Applies a prepared [RestorePlan] to the live stores. The UI only selects a
 * point and shows the result; safety copies, streaming order and temporary
 * archive cleanup live here and are covered by one test.
 */
class VaultRestoreService(
    private val tasks: suspend () -> FileStore?,
    private val checkins: suspend () -> FileStore?,
    private val account: suspend () -> FileStore?,
    private val notes: () -> Engine,
    private val notesDir: () -> String,
    private val safetyDirectory: File,
    /** Runs restore writes under the process-wide vault lock shared with sync. */
    private val vaultGate: VaultGate? = null,
) {
    suspend fun restorePlan(plan: RestorePlan): VaultBackup.RestoreResult = withContext(Dispatchers.IO) {
        if (!plan.complete) {
            plan.archive.delete()
            error("Backup point incomplete")
        }
        val taskStore = tasks() ?: error("Tasks are not ready")
        val checkinStore = checkins() ?: error("Check-ins are not ready")
        val accountStore = account() ?: error("Accounting is not ready")
        try {
            safetyDirectory.mkdirs()
            val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
            val safety = File(safetyDirectory, "auto-before-restore-$stamp-${System.nanoTime()}.zip")
            safety.outputStream().use { output ->
                VaultBackup.writeZip(
                    output,
                    taskStore,
                    notes(),
                    checkinStore,
                    accountStore,
                    notesDir(),
                )
            }
            pruneSafetyBackups(safetyDirectory, "auto-before-restore-")
            val taskResult = vaultGate.withWriteLock {
                plan.archive.inputStream().use { input ->
                    VaultBackup.restoreTasksZip(input, taskStore, safety, checkinStore, accountStore)
                }
            }
            vaultGate.withWriteLock {
                plan.archive.inputStream().use { input ->
                    VaultBackup.restoreNotesZip(input, notes(), notesDir())
                }
            }
            taskResult
        } finally {
            plan.archive.delete()
        }
    }

    suspend fun restoreManual(context: Context, source: Uri): VaultBackup.RestoreResult {
        val taskStore = tasks() ?: error("Tasks are not ready")
        return VaultBackup.restoreTasks(context, source, taskStore, checkins(), account())
    }

    suspend fun restoreNotes(context: Context, source: Uri): VaultBackup.NotesRestoreResult =
        VaultBackup.restoreNotes(context, source, notes(), notesDir())

    /** Keep the newest few pre-restore safety copies; older ones are only disk clutter. */
    private fun pruneSafetyBackups(directory: File, prefix: String, keep: Int = 5) {
        directory.listFiles()
            ?.filter { it.isFile && it.name.startsWith(prefix) }
            ?.sortedByDescending { it.name }
            ?.drop(keep)
            ?.forEach { runCatching { it.delete() } }
    }
}

private suspend fun <T> VaultGate?.withWriteLock(block: suspend () -> T): T =
    this?.withWriteLock(block) ?: block()
