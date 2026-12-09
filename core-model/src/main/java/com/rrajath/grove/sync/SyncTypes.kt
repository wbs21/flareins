package com.rrajath.grove.coremodel.sync

import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.ImmutableMap
import kotlinx.collections.immutable.persistentMapOf

sealed class SyncState {
    data object Idle : SyncState()
    data object Checking : SyncState()
    data class Pulling(val fileName: String, val index: Int, val total: Int) : SyncState()
    data class Done(val result: SyncResult) : SyncState()
    /** [message] is the failure's own text, or null when it had none (the UI then says "Sync failed"). */
    data class Error(val message: String?) : SyncState()
}

data class SyncResult(
    val pulled: ImmutableList<String>,
    val removed: ImmutableList<String>,
    /** Notebook file name → Syncthing conflict copy file name. */
    val conflicts: ImmutableMap<String, String>,
    val completedAt: Long,
    /**
     * Notebook file name → conflict copy, for copies whose notebook no longer
     * exists (deleted here while another device changed it). Not in [conflicts]:
     * there is no notebook row to mark, so the UI lists these on their own.
     */
    val orphanedConflicts: ImmutableMap<String, String> = persistentMapOf(),
)

/** Conflict resolution choices (PRD §6.4). */
enum class ConflictResolution { KEEP_CURRENT, KEEP_CONFLICT_COPY, KEEP_BOTH }

/**
 * Choices for a conflict copy whose notebook was deleted here while another
 * device changed it: bring the notebook back with the copy's text, or drop the copy.
 */
enum class OrphanResolution { RESTORE, DISCARD }

/** An orphaned conflict copy: its vault-relative [copyName] and its [text]. */
data class OrphanedConflictCopy(val copyName: String, val text: String)

