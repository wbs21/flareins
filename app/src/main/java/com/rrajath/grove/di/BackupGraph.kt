package com.rrajath.grove.di

import com.rrajath.grove.R
import com.rrajath.grove.settings.backup.AutoBackupContent
import com.rrajath.grove.settings.backup.AutoBackupManager
import com.rrajath.grove.settings.backup.BackupCatalog
import com.rrajath.grove.settings.backup.SafBackupDocuments
import com.rrajath.grove.settings.backup.SafBackupWriter
import com.rrajath.grove.settings.backup.VaultAutoBackupContent

/**
 * Automatic full-vault backup: writer, catalog and the due-based manager that
 * starts in [com.rrajath.grove.startup.StartupCoordinator].
 */
internal class BackupGraph(private val root: AppGraph) {

    private val app get() = root.app

    /** Writes `<app name>-backup.zip` (`flareins-backup.zip`) into the backup folder. */
    val autoBackupWriter: SafBackupWriter by lazy {
        SafBackupWriter(
            SafBackupDocuments(app.contentResolver),
            SafBackupWriter.fileNameFor(app.getString(R.string.app_name)),
        )
    }

    /** Lists and validates automatic-backup restore points. */
    val backupCatalog: BackupCatalog by lazy {
        BackupCatalog(autoBackupWriter)
    }

    /** The full-vault zip written by the automatic backup (same contents as the manual "Everything" export). */
    private val autoBackupContent: AutoBackupContent by lazy {
        VaultAutoBackupContent(
            tasks = root.fileStore,
            checkins = root.checkinsStore,
            account = root.accountStore,
            notes = { root.notesEngine },
            notesDir = root.notesDirRelative,
        )
    }

    /** Settings > Backup > Automatic backup: due-based, started at startup and checked on foreground/background. */
    val autoBackupManager: AutoBackupManager by lazy {
        AutoBackupManager(
            scope = root.appScope,
            settings = root.settingsRepository,
            content = autoBackupContent,
            writer = autoBackupWriter,
            status = root.settingsRepository,
            dispatchers = root.dispatchers,
        )
    }
}
