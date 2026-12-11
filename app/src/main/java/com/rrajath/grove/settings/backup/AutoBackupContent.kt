package com.rrajath.grove.settings.backup

import com.flareins.engine.Engine
import com.rrajath.grove.coreorg.vault.FileStore
import com.rrajath.grove.vault.VaultBackup
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext

/** Produces the automatic-backup file. [VaultAutoBackupContent] in the app, a fake in tests. */
fun interface AutoBackupContent {
    /** A full vault backup zip, or null while the task/check-in/account stores aren't ready. */
    suspend fun encode(): ByteArray?
}

/**
 * Builds the same zip as the manual "Everything" backup: `tasks/`, `checkins/`,
 * `account/`, `notes/` and the manifest from [VaultBackup.writeZip].
 */
class VaultAutoBackupContent(
    private val tasks: StateFlow<FileStore?>,
    private val checkins: StateFlow<FileStore?>,
    private val account: StateFlow<FileStore?>,
    private val notes: () -> Engine,
    /** Vault-relative Flare notes directory; only that subtree is backed up. */
    private val notesDir: String = "",
) : AutoBackupContent {

    override suspend fun encode(): ByteArray? = withContext(Dispatchers.IO) {
        val taskStore = tasks.value ?: return@withContext null
        val checkinStore = checkins.value ?: return@withContext null
        val accountStore = account.value ?: return@withContext null
        ByteArrayOutputStream().use { output ->
            VaultBackup.writeZip(output, taskStore, notes(), checkinStore, accountStore, notesDir)
            output.toByteArray()
        }
    }
}
