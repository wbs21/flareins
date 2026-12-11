package com.rrajath.grove.vault

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The user-picked tree plus the document ids of its Flare data subtree.
 * [flareDocId] is the `FlareIns/` child; `tasks/`, `notes/`, `checkins/` and
 * `account/` live below it. Each store keeps the original tree URI (so the
 * picker's persisted permission applies) and starts at its own child id.
 */
data class SafVaultRoots(
    val root: Uri,
    val flareDocId: String,
    val tasksDocId: String,
    val notesDocId: String,
    val checkinsDocId: String? = null,
    val accountDocId: String? = null,
)

/**
 * Creates/uses `FlareIns/{tasks,notes,checkins,account}` inside a user-picked
 * tree and returns their document ids. A scoped [SafFileStore] starts at one of
 * those ids, so each store never walks the other subtrees.
 */
object SafVault {
    private const val MIME_DIR = DocumentsContract.Document.MIME_TYPE_DIR

    suspend fun prepare(context: Context, root: Uri, flareDirName: String): SafVaultRoots? =
        withContext(Dispatchers.IO) {
            runCatching {
                val rootDocId = DocumentsContract.getTreeDocumentId(root)
                val flare = childDocId(context, root, rootDocId, flareDirName) ?: return@runCatching null
                val tasks = childDocId(context, root, flare, "tasks") ?: return@runCatching null
                val notes = childDocId(context, root, flare, "notes") ?: return@runCatching null
                val checkins = childDocId(context, root, flare, "checkins") ?: return@runCatching null
                val account = childDocId(context, root, flare, "account") ?: return@runCatching null
                SafVaultRoots(
                    root = root,
                    flareDocId = flare,
                    tasksDocId = tasks,
                    notesDocId = notes,
                    checkinsDocId = checkins,
                    accountDocId = account,
                )
            }.getOrNull()
        }

    /** Resolves or creates one child folder under an already-picked tree. */
    suspend fun ensureChild(context: Context, root: Uri, name: String): String? =
        withContext(Dispatchers.IO) {
            runCatching {
                val rootDocId = DocumentsContract.getTreeDocumentId(root)
                childDocId(context, root, rootDocId, name)
            }.getOrNull()
        }

    /** Resolves or creates one child folder under an explicit parent document id. */
    suspend fun ensureChild(context: Context, root: Uri, parentDocId: String, name: String): String? =
        withContext(Dispatchers.IO) {
            runCatching { childDocId(context, root, parentDocId, name) }.getOrNull()
        }

    fun displayName(uri: Uri?): String = displayPath(uri).substringAfterLast('/')

    /** The document-tree path shown to the user, e.g. `Documents/FlareIns`. */
    fun displayPath(uri: Uri?): String {
        if (uri == null) return ""
        val docId = runCatching { DocumentsContract.getTreeDocumentId(uri) }.getOrNull().orEmpty()
        val path = docId.substringAfter(':', docId).trim('/')
        return path.ifBlank { docId }
    }

    private fun childDocId(
        context: Context,
        root: Uri,
        rootDocId: String,
        name: String,
    ): String? {
        val resolver = context.contentResolver
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(root, rootDocId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
        )
        var existing: String? = null
        resolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
            while (cursor.moveToNext()) {
                if (!cursor.getString(1).equals(name, ignoreCase = true)) continue
                if (cursor.getString(2) != MIME_DIR) return null
                existing = cursor.getString(0)
                break
            }
        }
        existing?.let { return it }
        val parentUri = DocumentsContract.buildDocumentUriUsingTree(root, rootDocId)
        val created = runCatching {
            DocumentsContract.createDocument(resolver, parentUri, MIME_DIR, name)
        }.getOrNull() ?: return null
        return DocumentsContract.getDocumentId(created)
    }
}
