package com.rrajath.grove.ui.agenda

import com.rrajath.grove.coredata.data.GroveDatabase
import com.rrajath.grove.coredata.data.toNoteMeta
import com.rrajath.grove.coreagenda.AgendaIndex
import com.rrajath.grove.coremodel.search.NoteMeta
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** Room-backed implementation of the agenda's read-only index port. */
internal class RoomAgendaIndex(private val database: GroveDatabase) : AgendaIndex {
    override fun plannedNotes(): Flow<List<NoteMeta>> =
        database.indexDao().plannedNotes().map { rows -> rows.map { it.toNoteMeta() } }

    override fun undatedTasks(): Flow<List<NoteMeta>> =
        database.indexDao().undatedTasks().map { rows -> rows.map { it.toNoteMeta() } }

    override fun allTasks(): Flow<List<NoteMeta>> =
        database.indexDao().allTasks().map { rows -> rows.map { it.toNoteMeta() } }
}
