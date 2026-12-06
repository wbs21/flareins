package com.rrajath.grove.vault

import android.content.Context
import android.net.Uri

/**
 * Persisted vault-root choice. SharedPreferences (not DataStore) so the
 * application can read the chosen tree URIs synchronously while building its
 * file stores at startup.
 */
object VaultLocation {
    private const val PREFS = "flareins_vault_location"
    private const val KEY_ROOT = "root_uri"
    private const val KEY_TASKS = "tasks_doc_id"
    private const val KEY_NOTES = "notes_doc_id"

    data class Stored(
        val root: Uri?,
        val tasksDocId: String?,
        val notesDocId: String?,
    ) {
        val isCustom: Boolean
            get() = root != null && !tasksDocId.isNullOrBlank() && !notesDocId.isNullOrBlank()
    }

    fun load(context: Context): Stored {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return Stored(
            root = prefs.getString(KEY_ROOT, null)?.let(Uri::parse),
            tasksDocId = prefs.getString(KEY_TASKS, null),
            notesDocId = prefs.getString(KEY_NOTES, null),
        )
    }

    fun save(context: Context, roots: SafVaultRoots) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_ROOT, roots.root.toString())
            .putString(KEY_TASKS, roots.tasksDocId)
            .putString(KEY_NOTES, roots.notesDocId)
            .commit()
    }

    fun clear(context: Context) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
    }
}
