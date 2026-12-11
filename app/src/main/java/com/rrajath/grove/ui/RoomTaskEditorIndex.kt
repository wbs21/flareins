package com.rrajath.grove.ui

import com.rrajath.grove.coredata.data.GroveDatabase
import com.rrajath.grove.coreorg.vault.Notebook
import com.rrajath.grove.orgeditorui.ui.editor.LinkSearchItem
import com.rrajath.grove.orgeditorui.ui.editor.linkSearchIndex
import com.rrajath.grove.taskeditor.port.TaskEditorIndex
import com.rrajath.grove.taskeditor.port.TaskNoteLocation
import kotlinx.collections.immutable.ImmutableList

/** Room-backed implementation of the task editor's read-only index port. */
class RoomTaskEditorIndex(private val database: GroveDatabase) : TaskEditorIndex {
    private val dao get() = database.indexDao()

    override suspend fun allTagStrings(): List<String> = dao.allTagStrings()

    override suspend fun notebooks(): List<Notebook> = dao.notebooks().map {
        Notebook(it.fileName, it.noteCount, it.lastModified)
    }

    override suspend fun noteLocationByOrgId(id: String): TaskNoteLocation? =
        dao.noteLocationByOrgId(id)?.let { TaskNoteLocation(it.fileName, it.lineIndex) }

    override suspend fun noteLocationByCustomId(customId: String): TaskNoteLocation? =
        dao.noteLocationByCustomId(customId)?.let { TaskNoteLocation(it.fileName, it.lineIndex) }

    override suspend fun notebookByOrgId(id: String): String? = dao.notebookByOrgId(id)

    override suspend fun propertyKeyCounts(): Map<String, Int> =
        database.headingOutlines.propertyKeyCounts()

    override suspend fun linkPickerSearchIndex(): ImmutableList<LinkSearchItem> =
        database.headingOutlines.outlineSnapshot().linkSearchIndex()

    override suspend fun refileSearchIndex(): ImmutableList<LinkSearchItem> =
        database.headingOutlines.outlineSnapshot().linkSearchIndex()
}
