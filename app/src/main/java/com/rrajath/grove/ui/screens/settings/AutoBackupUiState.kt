package com.rrajath.grove.ui.screens.settings

/**
 * Automatic settings-backup state surfaced to the backup UI. Kept in its own
 * file because the old Bloom backup page was removed; the background
 * [com.rrajath.grove.settings.backup.AutoBackupManager] still records this
 * state for the settings repository.
 */
data class AutoBackupUiState(
    val enabled: Boolean = false,
    val treeUri: String? = null,
    val lastSuccessAt: Long? = null,
    val error: Boolean = false,
    /** Whether `<app name>-settings.json` exists in [treeUri]; gates Restore. */
    val fileExists: Boolean = false,
)
