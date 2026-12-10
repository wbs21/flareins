// i18n: Markdown markup templates are file syntax, never translated.
package com.rrajath.grove.notesfeature.ui.notes

import androidx.compose.ui.text.TextRange

/** Text plus the selection to restore after a formatting toolbar action. */
data class MarkdownEdit(val text: String, val selection: TextRange)

/**
 * Pure text operations behind the Markdown formatting toolbar. Kept free of
 * Compose state so the cursor and selection behaviour is unit-testable.
 */
object MarkdownEditing {

    /** Wrap the selection, or insert `open + placeholder + close` at the cursor. */
    fun wrap(
        text: String,
        selection: TextRange,
        open: String,
        close: String = open,
        placeholder: String = "",
    ): MarkdownEdit {
        val start = selection.min.coerceIn(0, text.length)
        val end = selection.max.coerceIn(start, text.length)
        if (start == end) {
            val insertion = open + placeholder + close
            val newText = text.substring(0, start) + insertion + text.substring(start)
            val inner = start + open.length
            return MarkdownEdit(newText, TextRange(inner, inner + placeholder.length))
        }
        val selected = text.substring(start, end)
        val newText = text.substring(0, start) + open + selected + close + text.substring(end)
        return MarkdownEdit(
            newText,
            TextRange(start + open.length, start + open.length + selected.length),
        )
    }

    fun insert(
        text: String,
        selection: TextRange,
        snippet: String,
        selectFrom: Int = snippet.length,
        selectTo: Int = selectFrom,
    ): MarkdownEdit {
        val at = selection.min.coerceIn(0, text.length)
        return MarkdownEdit(
            text.substring(0, at) + snippet + text.substring(at),
            TextRange(at + selectFrom, at + selectTo),
        )
    }

    /** `[[]]` button: wrap the selection or insert an Obsidian wikilink template. */
    fun link(text: String, selection: TextRange): MarkdownEdit {
        if (!selection.collapsed) return wrap(text, selection, "[[", "]]")
        val at = selection.min.coerceIn(0, text.length)
        val snippet = "[[link]]"
        return MarkdownEdit(
            text.substring(0, at) + snippet + text.substring(at),
            TextRange(at + 2, at + 6),
        )
    }

    /**
     * Cycle the current line through `#` … `######` and back to plain text,
     * matching the star button's behaviour in the org editor.
     */
    fun cycleHeading(text: String, cursor: Int): MarkdownEdit {
        val at = cursor.coerceIn(0, text.length)
        val lineStart = if (at <= 0) {
            0
        } else {
            val newline = text.lastIndexOf('\n', at - 1)
            if (newline < 0) 0 else newline + 1
        }
        val lineEnd = text.indexOf('\n', lineStart).let { if (it < 0) text.length else it }
        val line = text.substring(lineStart, lineEnd)
        val match = HEADING.matchEntire(line)
        val oldMarker = match?.groupValues?.get(1).orEmpty()
        val body = if (match != null) match.groupValues[2] else line
        val newMarker = when {
            oldMarker.isEmpty() -> "# "
            oldMarker.length >= 6 -> ""
            else -> "#".repeat(oldMarker.length + 1) + " "
        }
        val newLine = newMarker + body
        val newText = text.substring(0, lineStart) + newLine + text.substring(lineEnd)
        val newCursor = (at + newMarker.length - oldMarker.length)
            .coerceIn(lineStart, lineStart + newLine.length)
        return MarkdownEdit(newText, TextRange(newCursor))
    }

    /** Add or remove two leading spaces on every line the selection touches. */
    fun indent(text: String, selection: TextRange, delta: Int): MarkdownEdit {
        val min = selection.min.coerceIn(0, text.length)
        val max = selection.max.coerceIn(min, text.length)
        val firstStart = lineStart(text, min)
        // A selection ending exactly at a line start does not include that line.
        val effectiveMax = if (max > min && max > 0 && text[max - 1] == '\n') max - 1 else max
        val lastStart = lineStart(text, effectiveMax)
        val lastEnd = lineEnd(text, lastStart)

        var result = text
        var cursor = selection.start
        var end = selection.end
        val starts = mutableListOf<Int>()
        var start = firstStart
        while (start <= lastEnd) {
            starts += start
            val newline = result.indexOf('\n', start)
            if (newline < 0 || newline >= lastEnd) break
            start = newline + 1
        }
        for (lineStartIndex in starts.asReversed()) {
            val lineEndIndex = lineEnd(result, lineStartIndex)
            val line = result.substring(lineStartIndex, lineEndIndex)
            val replacement = if (delta > 0) {
                "  $line"
            } else {
                when {
                    line.startsWith("  ") -> line.removePrefix("  ")
                    line.startsWith("\t") -> line.removePrefix("\t")
                    else -> line
                }
            }
            if (replacement == line) continue
            val change = replacement.length - line.length
            result = result.substring(0, lineStartIndex) + replacement + result.substring(lineEndIndex)
            if (cursor >= lineStartIndex) cursor += change
            if (end >= lineStartIndex) end += change
        }
        return MarkdownEdit(
            result,
            TextRange(cursor.coerceIn(0, result.length), end.coerceIn(0, result.length)),
        )
    }

    private fun lineStart(text: String, at: Int): Int {
        if (at <= 0) return 0
        val newline = text.lastIndexOf('\n', at - 1)
        return if (newline < 0) 0 else newline + 1
    }

    private fun lineEnd(text: String, from: Int): Int {
        val newline = text.indexOf('\n', from)
        return if (newline < 0) text.length else newline
    }

    private val HEADING = Regex("""^(#{1,6})\s+(.*)$""")
}
