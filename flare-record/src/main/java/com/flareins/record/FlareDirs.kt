package com.flareins.record

/**
 * Directory names of the Flare-owned libraries under the vault's Flare root.
 * Shared by the record merger and the app's `FlareVaultLayout` so the layout
 * is declared once.
 */
object FlareDirs {
    const val TASKS = "tasks"
    const val CHECKINS = "checkins"
    const val ACCOUNT = "account"
    const val NOTES = "notes"
    const val ATTACHMENTS = "attachments"
}
