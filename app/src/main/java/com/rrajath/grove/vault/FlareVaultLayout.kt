package com.rrajath.grove.vault

import com.flareins.engine.VaultPathPolicy
import java.io.File

/**
 * Canonical layout shared by the app's private vault and an Obsidian vault:
 *
 * ```
 * Vault/
 * ├── FlareIns/
 * │   ├── tasks/
 * │   ├── checkins/
 * │   ├── account/
 * │   └── notes/
 * │       └── attachments/
 * ├── Projects/
 * ├── Daily/
 * └── Assets/
 * ```
 *
 * [vaultRoot] is the whole Obsidian mirror; [flareRoot] is the app-owned data
 * subtree. Sync covers [vaultRoot], while task/check-in/account storage and the
 * default new-note location stay under [flareRoot].
 */
data class FlareVaultLayout(
    val vaultRoot: File,
    /** Directory name for the Flare-owned subtree; the app passes its localized app name. */
    val flareDirName: String,
) {
    val flareRoot: File = File(vaultRoot, flareDirName)
    val tasksRoot: File = File(flareRoot, TASKS_DIR)
    val checkinsRoot: File = File(flareRoot, CHECKINS_DIR)
    val accountRoot: File = File(flareRoot, ACCOUNT_DIR)

    /** Default directory for notes created by FlareIns, not the notes engine root. */
    val notesRoot: File = File(flareRoot, NOTES_DIR)
    val attachmentsRoot: File = File(notesRoot, ATTACHMENTS_DIR)

    /** FlareIns' own backups only cover [flareRoot]. */
    val backupRoot: File = flareRoot

    /** Creates the Flare-owned subtree; the rest of the vault is user content. */
    fun createFlareDirs() {
        tasksRoot.mkdirs()
        checkinsRoot.mkdirs()
        accountRoot.mkdirs()
        attachmentsRoot.mkdirs()
    }

    companion object {
        const val TASKS_DIR = com.flareins.record.FlareDirs.TASKS
        const val CHECKINS_DIR = com.flareins.record.FlareDirs.CHECKINS
        const val ACCOUNT_DIR = com.flareins.record.FlareDirs.ACCOUNT
        const val NOTES_DIR = com.flareins.record.FlareDirs.NOTES
        const val ATTACHMENTS_DIR = com.flareins.record.FlareDirs.ATTACHMENTS
    }
}

/**
 * The one exclusion policy for app-side vault scanning. Sync, search, file
 * browsing and backup call this rather than maintaining their own lists. The
 * canonical rules live in [VaultPathPolicy] so the LAN client and the desktop
 * plugin can share them.
 */
object VaultScanPolicy {
    fun isExcluded(relativePath: String): Boolean = VaultPathPolicy.isExcluded(relativePath)

    fun isSafeRelativePath(relativePath: String): Boolean =
        VaultPathPolicy.isSafeRelativePath(relativePath)
}
