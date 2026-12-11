package com.rrajath.grove.coreagenda

import com.rrajath.grove.coremodel.search.NoteMeta
import kotlinx.coroutines.flow.Flow

/**
 * Read-only projections of the rebuildable note index that the Agenda screen
 * needs. `:app` implements this over Room; `:feature-agenda` only sees these
 * flows, so it never needs a compile dependency on `:core-data`.
 */
interface AgendaIndex {
    /** Rows with a SCHEDULED, DEADLINE, or bare active timestamp. */
    fun plannedNotes(): Flow<List<NoteMeta>>

    /** Open tasks with no plan, shown in the "No date" section. */
    fun undatedTasks(): Flow<List<NoteMeta>>

    /** Every heading carrying a TODO-type keyword, DONE included. */
    fun allTasks(): Flow<List<NoteMeta>>
}
