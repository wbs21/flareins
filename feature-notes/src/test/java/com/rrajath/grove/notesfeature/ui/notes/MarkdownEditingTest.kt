package com.rrajath.grove.notesfeature.ui.notes

import androidx.compose.ui.text.TextRange
import org.junit.Assert.assertEquals
import org.junit.Test

class MarkdownEditingTest {

    @Test
    fun `wrap at the cursor inserts a pair and puts the cursor inside`() {
        val result = MarkdownEditing.wrap("hello", TextRange(5), "**")
        assertEquals("hello****", result.text)
        assertEquals(TextRange(7), result.selection)
    }

    @Test
    fun `wrap with a selection surrounds the selected text`() {
        val result = MarkdownEditing.wrap("say hello now", TextRange(4, 9), "**")
        assertEquals("say **hello** now", result.text)
        assertEquals("hello", result.text.substring(result.selection.min, result.selection.max))
    }

    @Test
    fun `wrap supports distinct open and close markers`() {
        val result = MarkdownEditing.wrap("word", TextRange(0, 4), "<u>", "</u>")
        assertEquals("<u>word</u>", result.text)
    }

    @Test
    fun `link at the cursor selects the link placeholder`() {
        val result = MarkdownEditing.link("see ", TextRange(4))
        assertEquals("see [[link]]", result.text)
        assertEquals("link", result.text.substring(result.selection.min, result.selection.max))
    }

    @Test
    fun `link with a selection keeps the selected title`() {
        val result = MarkdownEditing.link("see my note", TextRange(4, 11))
        assertEquals("see [[my note]]", result.text)
    }

    @Test
    fun `heading cycles from plain text up to six and back`() {
        var text = "title"
        var cursor = 2
        val levels = listOf("# ", "## ", "### ", "#### ", "##### ", "###### ")
        for (level in levels) {
            val edit = MarkdownEditing.cycleHeading(text, cursor)
            text = edit.text
            cursor = edit.selection.start
            assertEquals(level + "title", text)
        }
        val plain = MarkdownEditing.cycleHeading(text, cursor)
        assertEquals("title", plain.text)
    }

    @Test
    fun `heading cycles the line under the cursor only`() {
        val text = "first\nsecond\nthird"
        val edit = MarkdownEditing.cycleHeading(text, 8)
        assertEquals("first\n# second\nthird", edit.text)
    }

    @Test
    fun `indent adds two spaces to the current line`() {
        val edit = MarkdownEditing.indent("item", TextRange(2), 1)
        assertEquals("  item", edit.text)
        assertEquals(4, edit.selection.start)
    }

    @Test
    fun `indent removes two spaces`() {
        val edit = MarkdownEditing.indent("  item", TextRange(4), -1)
        assertEquals("item", edit.text)
        assertEquals(2, edit.selection.start)
    }

    @Test
    fun `indent applies to every selected line`() {
        val edit = MarkdownEditing.indent("one\ntwo\nthree", TextRange(0, 7), 1)
        assertEquals("  one\n  two\nthree", edit.text)
    }

    @Test
    fun `insert places the cursor after the snippet by default`() {
        val edit = MarkdownEditing.insert("a", TextRange(1), "\n- [ ] ")
        assertEquals("a\n- [ ] ", edit.text)
        assertEquals(edit.text.length, edit.selection.start)
    }
}
