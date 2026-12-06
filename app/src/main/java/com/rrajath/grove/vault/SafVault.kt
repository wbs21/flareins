package com.rrajath.grove.vault

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The user-picked tree plus the document ids of its `tasks/` and `notes/`
 * children. Both stores keep the original tree URI (so the picker's persisted
 * permission applies) and start at their own child document id.
 */
data class SafVaultRoots(
    val root: Uri,
    val tasksDocId: String,
    val notesDocId: String,
)

/**
 * Creates/uses `tasks/` and `notes/` inside a user-picked tree and returns
 * their document ids. A scoped [SafFileStore] starts at one of those ids, so
 * the task store and notes backend never walk the other subtree.
 */
object SafVault {
    private const val MIME_DIR = DocumentsContract.Document.MIME_TYPE_DIR

    suspend fun prepare(context: Context, root: Uri): SafVaultRoots? = withContext(Dispatchers.IO) {
        runCatching {
            val resolver = context.contentResolver
            val rootDocId = DocumentsContract.getTreeDocumentId(root)
            val tasks = childDocId(context, root, rootDocId, "tasks") ?: return@runCatching null
            val notes = childDocId(context, root, rootDocId, "notes") ?: return@runCatching null
            SafVaultRoots(root = root, tasksDocId = tasks, notesDocId = notes)
        }.getOrNull()
    }

    fun displayName(uri: Uri?): String {
        if (uri == null) return ""
        val docId = runCatching { DocumentsContract.getTreeDocumentId(uri) }.getOrNull().orEmpty()
        val path = docId.substringAfter(':', docId).trim('/')
        return path.substringAfterLast('/')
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
                if (cursor.getString(1) != name) continue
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
