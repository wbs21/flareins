package com.rrajath.grove.taskeditor.ui.vault

import com.rrajath.grove.coreorg.org.OrgDocument
import com.rrajath.grove.coreorg.org.OrgParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class DocumentPendingEditStateTest {

    @Test
    fun `binds a buffer and reports it only for its own file`() {
        val state = DocumentPendingEditState()
        val edit = PendingEdit("a.org", lineIndex = 2, text = "* A")
        state.bind(edit)

        assertSame(edit, state.edit)
        assertEquals("a.org", state.fileName)
        assertSame(edit, state.forFile("a.org"))
        assertNull(state.forFile("b.org"))
        assertTrue(state.holds("a.org"))
        assertFalse(state.holds("b.org"))
    }

    @Test
    fun `folding text replaces the buffer and notifies the editor`() {
        val state = DocumentPendingEditState()
        var notified: String? = null
        state.bind(PendingEdit("a.org", 0, "* old"), onBufferChanged = { notified = it })

        state.fold(state.edit!!, "* new")

        assertEquals("* new", state.edit?.text)
        assertEquals("* new", notified)
    }

    @Test
    fun `persist and clear drops the buffer and notifies the editor`() {
        val state = DocumentPendingEditState()
        var persisted = 0
        state.bind(PendingEdit("a.org", 0, "* A"), onPersisted = { persisted++ })

        state.persistAndClear()

        assertNull(state.edit)
        assertEquals(1, persisted)
    }

    @Test
    fun `bind with a null edit resets callbacks`() {
        val state = DocumentPendingEditState()
        var persisted = 0
        state.bind(PendingEdit("a.org", 0, "* A"), onPersisted = { persisted++ })
        state.bind(null)
        state.persistAndClear()

        assertEquals(0, persisted)
    }
}

class DocumentEditTrailTest {

    private fun doc(text: String): OrgDocument = OrgParser.parse(text)

    @Test
    fun `path follows contiguous trail steps`() {
        val a = doc("* A\n")
        val b = doc("* A\n* B\n")
        val c = doc("* A\n* B\n* C\n")
        val trail = listOf(EditStep(a, b, null), EditStep(b, c, null))

        assertEquals(trail, pathBetween(trail, a, c))
        assertEquals(listOf(trail[0]), pathBetween(trail, a, b))
        assertEquals(listOf(trail[1]), pathBetween(trail, b, c))
    }

    @Test
    fun `path rejects a destination the trail never reached`() {
        val a = doc("* A\n")
        val b = doc("* A\n* B\n")
        val unrelated = doc("* Z\n")

        assertNull(pathBetween(listOf(EditStep(a, b, null)), a, unrelated))
    }

    @Test
    fun `empty trail only resolves an unchanged document`() {
        val a = doc("* A\n")
        val same = doc("* A\n")

        assertEquals(emptyList<EditStep>(), pathBetween(emptyList(), a, same))
        assertNull(pathBetween(emptyList(), a, doc("* B\n")))
    }

    @Test
    fun `explicit remap wins over the line diff`() {
        val before = doc("* A\n* B\n")
        val after = doc("* B\n* A\n")
        val step = EditStep(before, after) { line -> if (line == 0) 1 else 0 }

        assertEquals(1, step.heading(0))
        assertEquals(0, step.heading(1))
    }
}
