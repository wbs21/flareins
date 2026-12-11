package com.rrajath.grove.settings.backup

import com.flareins.engine.Engine
import com.rrajath.grove.coreorg.vault.FileStore
import com.rrajath.grove.vault.VaultBackup
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext

/** A backup zip plus a stable fingerprint of its file contents, ignoring manifest timestamps. */
data class AutoBackupFile(
    val bytes: ByteArray,
    val signature: String,
)

/** Produces the automatic-backup file. [VaultAutoBackupContent] in the app, a fake in tests. */
fun interface AutoBackupContent {
    /** A full vault backup, or null while the task/check-in/account stores aren't ready. */
    suspend fun encode(): AutoBackupFile?

    /** Stable content signature, without building the zip when the implementation supports it. */
    suspend fun signature(): String? = encode()?.signature

    /** Stream a full zip into [output]; false while the stores aren't ready. */
    suspend fun writeTo(output: OutputStream): Boolean {
        val file = encode() ?: return false
        output.write(file.bytes)
        return true
    }

    /**
     * Walk every backup entry without building a zip. Returns false when the
     * implementation cannot stream (fake content in tests falls back to [encode]).
     */
    suspend fun streamEntries(visit: BackupEntryVisitor): Boolean = false
}

/**
 * Builds the same zip as [VaultBackup.writeZip]: `tasks/`, `checkins/`,
 * `account/`, `notes/` and the manifest. The signature deliberately excludes
 * the manifest's creation time so an unchanged vault is not backed up again.
 */
class VaultAutoBackupContent(
    private val tasks: StateFlow<FileStore?>,
    private val checkins: StateFlow<FileStore?>,
    private val account: StateFlow<FileStore?>,
    private val notes: () -> Engine,
    /** Vault-relative Flare notes directory; only that subtree is backed up. */
    private val notesDir: String = "",
) : AutoBackupContent {

    override suspend fun encode(): AutoBackupFile? = withContext(Dispatchers.IO) {
        if (!ready()) return@withContext null
        ByteArrayOutputStream().use { output ->
            val result = VaultBackup.writeZip(
                output,
                tasks.value,
                notes(),
                checkins.value,
                account.value,
                notesDir,
            )
            AutoBackupFile(bytes = output.toByteArray(), signature = result.contentHash)
        }
    }

    override suspend fun signature(): String? = withContext(Dispatchers.IO) {
        if (!ready()) return@withContext null
        VaultBackup.contentHash(tasks.value, notes(), checkins.value, account.value, notesDir)
    }

    override suspend fun writeTo(output: OutputStream): Boolean = withContext(Dispatchers.IO) {
        if (!ready()) return@withContext false
        VaultBackup.writeZip(output, tasks.value, notes(), checkins.value, account.value, notesDir)
        true
    }

    override suspend fun streamEntries(visit: BackupEntryVisitor): Boolean = withContext(Dispatchers.IO) {
        if (!ready()) return@withContext false
        VaultBackup.forEachContentEntry(
            tasks.value,
            notes(),
            checkins.value,
            account.value,
            notesDir,
            visit,
        )
        true
    }

    private fun ready(): Boolean =
        tasks.value != null && checkins.value != null && account.value != null
}
