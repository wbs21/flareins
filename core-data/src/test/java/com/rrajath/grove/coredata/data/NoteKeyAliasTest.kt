package com.rrajath.grove.coredata.data

import com.rrajath.grove.coremodel.search.NoteKey as ModelNoteKey
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Guards the Room/KSP-facing decision that `core-data.NoteKey` is only a
 * typealias of the shared model type. If someone turns it back into a separate
 * class, these assignments stop compiling and every DAO that returns a
 * `NoteKey` stops being assignable to the model type.
 */
class NoteKeyAliasTest {

    @Test
    fun `core-data NoteKey is the shared model NoteKey`() {
        val dataKey: NoteKey = ModelNoteKey("Inbox.org", 3)
        val modelKey: ModelNoteKey = dataKey

        assertEquals("Inbox.org", modelKey.fileName)
        assertEquals(3, modelKey.lineIndex)
    }

    @Test
    fun `lists of the two spellings are interchangeable`() {
        val fromDao: List<NoteKey> = listOf(ModelNoteKey("A.org", 1))
        val forUi: List<ModelNoteKey> = fromDao

        assertEquals(1, forUi.size)
    }
}
