package com.rrajath.grove.coremodel.sync

/**
 * Indexed state the engine diffs against the store. [isIndexed] is false for a
 * stub row (file discovered but not yet parsed) so the engine re-parses it even
 * if the revision already matches, e.g. after a sync interrupted mid-parse.
 */
data class KnownNotebook(
    val revision: String,
    val conflictFileName: String?,
    val isIndexed: Boolean = true,
)

/** Lightweight placeholder for a newly-discovered file, written before parsing. */
data class NotebookStub(
    val fileName: String,
    val revision: String,
    val lastModified: Long,
    val conflictFileName: String?,
)

/** Persistence boundary so the engine is unit-testable without Room. */
interface NoteIndex {
    /** Last indexed state per notebook file name. */
    suspend fun knownNotebooks(): Map<String, KnownNotebook>

    /**
     * Bulk-write placeholder rows for newly-discovered files in one shot, so
     * the notebook list surfaces every file immediately; [indexNotebook] then
     * fills in each notebook's real detail in the background.
     */
    suspend fun stubNotebooks(stubs: List<NotebookStub>)

    suspend fun indexNotebook(
        fileName: String,
        revision: String,
        text: String,
        lastModified: Long,
        conflictFileName: String?,
    )

    /** Update only the conflict marker (file content unchanged). */
    suspend fun setConflict(fileName: String, conflictFileName: String?)

    suspend fun removeNotebook(fileName: String)
}
