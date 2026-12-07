package com.rrajath.grove.ui.notes

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NotesSearchTagsTest {

    @Test
    fun `tags are ordered by use count then name`() {
        val ordered = orderedNoteSearchTags(
            catalog = listOf("journal", "idea", "project", "archive"),
            counts = mapOf("idea" to 5, "journal" to 5, "project" to 2),
        )

        assertEquals(listOf("idea", "journal", "project", "archive"), ordered)
    }

    @Test
    fun `selected tags stay first and the bar stays within its limit`() {
        val ordered = listOf("b", "c", "a", "d")

        assertEquals(
            listOf("d", "b", "c"),
            quickNoteSearchTags(ordered, selected = setOf("d"), limit = 3),
        )
        assertEquals(
            listOf("a", "d", "b"),
            quickNoteSearchTags(ordered, selected = setOf("d", "a"), limit = 3),
        )
    }

    @Test
    fun `multiple selected tags must all be present ignoring case`() {
        val noteTags = listOf("Journal", "idea")

        assertTrue(noteMatchesAllSelectedTags(noteTags, setOf("journal")))
        assertTrue(noteMatchesAllSelectedTags(noteTags, setOf("JOURNAL", "IDEA")))
        assertFalse(noteMatchesAllSelectedTags(noteTags, setOf("journal", "project")))
    }
}
