package com.rrajath.grove.widgetfeature.widget

import com.rrajath.grove.coreorg.org.OrgDocument
import com.rrajath.grove.coreorg.org.OrgHeadline
import com.rrajath.grove.coreorg.org.OrgKeywords
import com.rrajath.grove.coreorg.org.OrgParser

/**
 * Minimal Org text insertion for the widget's task composer. The removed
 * Capture feature used to provide this; tasks now only ever target
 * `tasks.org`, so the widget keeps the small helper it needs locally.
 */
internal object TaskInsert {

    data class Insertion(val newText: String, val insertedAtLine: Int)

    private val STARS = Regex("""^(\*+)\s+(.*)$""")
    private val HEADING_STARS = Regex("""^\*+(?=[ \t])""")

    /**
     * Inserts [entry] as the last child of the heading at [headingPath] (exact
     * titles, outermost first). An empty path means the bottom of the file.
     * Returns null when any heading along the path is missing.
     */
    fun insertUnderPath(
        docText: String,
        headingPath: List<String>,
        entry: String,
        keywords: OrgKeywords = OrgKeywords.DEFAULT,
    ): Insertion? {
        if (headingPath.isEmpty()) return spliceEntry(docText, endOfFileLine(docText), normalizeEntry(entry, 1))
        val doc = OrgParser.parse(docText, keywords)
        val heading = findByPath(doc, headingPath) ?: return null
        return spliceEntry(docText, subtreeEnd(doc, heading), normalizeEntry(entry, heading.level + 1))
    }

    private fun findByPath(doc: OrgDocument, path: List<String>): OrgHeadline? {
        if (path.isEmpty()) return null
        var target: OrgHeadline? = null
        for (title in path) {
            val siblings = target?.let { doc.directChildren(it) }
                ?: doc.headlines.filter { doc.parent(it) == null }
            target = siblings.firstOrNull { it.title == title } ?: return null
        }
        return target
    }

    private fun subtreeEnd(doc: OrgDocument, h: OrgHeadline): Int {
        val last = doc.subtree(h).lastOrNull() ?: h
        return last.contentEnd
    }

    private fun endOfFileLine(text: String): Int {
        if (text.isEmpty()) return 0
        val lines = text.split("\n")
        return if (lines.last().isEmpty()) lines.size - 1 else lines.size
    }

    private fun normalizeEntry(entry: String, level: Int): List<String> {
        val lines = entry.trimEnd('\n').split("\n")
        val first = lines.first()
        val m = STARS.matchEntire(first)
        val headingText = (m?.groupValues?.get(2) ?: first).trim()
        val heading = "*".repeat(level) + " " + headingText
        val shift = level - (m?.groupValues?.get(1)?.length ?: 1)
        return listOf(heading) + lines.drop(1).map { shiftHeading(it, shift, level) }
    }

    private fun shiftHeading(line: String, shift: Int, minLevel: Int): String {
        val stars = HEADING_STARS.find(line)?.value ?: return line
        val level = (stars.length + shift).coerceAtLeast(minLevel)
        return "*".repeat(level) + line.substring(stars.length)
    }

    private fun spliceEntry(text: String, atLine: Int, entryLines: List<String>): Insertion {
        if (text.isEmpty()) {
            return Insertion(entryLines.joinToString("\n") + "\n", 0)
        }
        val lines = text.split("\n").toMutableList()
        var at = atLine.coerceIn(0, lines.size)
        if (at == lines.size && lines.last().isEmpty()) at--
        lines.addAll(at, entryLines)
        return Insertion(lines.joinToString("\n"), at)
    }
}
