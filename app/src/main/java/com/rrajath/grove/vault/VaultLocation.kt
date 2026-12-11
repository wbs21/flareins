package com.rrajath.grove.vault

import android.content.Context
import android.net.Uri
import androidx.core.content.edit

/**
 * Persisted vault-root choice. SharedPreferences (not DataStore) so the
 * application can read the chosen tree URIs synchronously while building its
 * file stores at startup.
 */
object VaultLocation {
    private const val PREFS = "flareins_vault_location"
    private const val KEY_ROOT = "root_uri"
    private const val KEY_FLARE = "flare_doc_id"
    private const val KEY_TASKS = "tasks_doc_id"
    private const val KEY_NOTES = "notes_doc_id"
    private const val KEY_CHECKINS = "checkins_doc_id"
    private const val KEY_ACCOUNT = "account_doc_id"

    data class Stored(
        val root: Uri?,
        /** The `FlareIns/` child that owns tasks, notes, check-ins and accounting. */
        val flareDocId: String?,
        val tasksDocId: String?,
        val notesDocId: String?,
        val checkinsDocId: String? = null,
        val accountDocId: String? = null,
    ) {
        val isCustom: Boolean
            get() = root != null &&
                !flareDocId.isNullOrBlank() &&
                !tasksDocId.isNullOrBlank() &&
                !notesDocId.isNullOrBlank()
    }

    fun load(context: Context): Stored {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return Stored(
            root = prefs.getString(KEY_ROOT, null)?.let(Uri::parse),
            flareDocId = prefs.getString(KEY_FLARE, null),
            tasksDocId = prefs.getString(KEY_TASKS, null),
            notesDocId = prefs.getString(KEY_NOTES, null),
            checkinsDocId = prefs.getString(KEY_CHECKINS, null),
            accountDocId = prefs.getString(KEY_ACCOUNT, null),
        )
    }

    fun save(context: Context, roots: SafVaultRoots) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit {
            putString(KEY_ROOT, roots.root.toString())
            putString(KEY_FLARE, roots.flareDocId)
            putString(KEY_TASKS, roots.tasksDocId)
            putString(KEY_NOTES, roots.notesDocId)
            putString(KEY_CHECKINS, roots.checkinsDocId)
            putString(KEY_ACCOUNT, roots.accountDocId)
        }
    }

    /** Persists the lazily-created `checkins/` document id for an existing SAF vault. */
    fun saveCheckinsDocId(context: Context, docId: String) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit {
            putString(KEY_CHECKINS, docId)
        }
    }

    /** Persists the lazily-created `account/` document id for an existing SAF vault. */
    fun saveAccountDocId(context: Context, docId: String) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit {
            putString(KEY_ACCOUNT, docId)
        }
    }

    fun clear(context: Context) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit {
            clear()
        }
    }
}
