// i18n: org syntax written to .org files, never translate
package com.rrajath.grove.coreorg.org

/**
 * Line-level helpers shared by the [OrgMutations] implementation objects
 * (planning, clock, checklist, metadata, structure, notes).
 *
 * Everything here is pure text manipulation over an already-parsed
 * [OrgDocument]; moving it out of the `OrgMutations` façade keeps that object
 * a stable public surface without changing any of its behavior.
 */
internal object OrgMutationSupport {

    fun headlineLine(
        level: Int,
        keyword: String?,
        priority: Char?,
        title: String,
        tags: List<String>,
    ): String = buildString {
        append("*".repeat(level))
        keyword?.let { append(' ').append(it) }
        priority?.let { append(" [#").append(it).append(']') }
        if (title.isNotEmpty()) append(' ').append(title)
        if (tags.isNotEmpty()) {
            append("  ").append(tags.joinToString(":", prefix = ":", postfix = ":"))
        }
    }

    fun leadingWhitespace(line: String): String = line.takeWhile { it == ' ' || it == '\t' }

    fun isMetadataLine(line: String): Boolean {
        val t = line.trim().uppercase()
        return isPlanningLine(line) || t == ":PROPERTIES:" || t == ":LOGBOOK:"
    }

    /**
     * Indentation for a metadata line (planning, drawer, active-timestamp line)
     * newly added under [h], so it matches how the file already writes them:
     * [h]'s own metadata first, else the first other heading's. A file that
     * indents to heading level + 1 (Emacs' `org-adapt-indentation`) gets
     * [h]'s level + 1; a fixed indent is copied as-is; none means column 0.
     */
    fun metadataIndent(doc: OrgDocument, h: OrgHeadline): String {
        fun firstMetadataIndent(of: OrgHeadline): String? =
            firstMetadataLine(doc, of)?.let { leadingWhitespace(doc.lines[it]) }
        firstMetadataIndent(h)?.let { return it }
        for (other in doc.headlines) {
            if (other.lineIndex == h.lineIndex) continue
            val indent = firstMetadataIndent(other) ?: continue
            return when {
                indent.isEmpty() -> ""
                indent.all { it == ' ' } && indent.length == other.level + 1 -> " ".repeat(h.level + 1)
                else -> indent
            }
        }
        return ""
    }

    /** The line of [h]'s first non-blank section line, when it's a metadata line; what [metadataIndent] reads. */
    fun firstMetadataLine(doc: OrgDocument, h: OrgHeadline): Int? =
        (h.lineIndex + 1 until minOf(h.contentEnd, doc.lines.size))
            .firstOrNull { !doc.lines[it].isBlank() }
            ?.takeIf { isMetadataLine(doc.lines[it]) }

    fun planningLine(p: Planning): String? {
        val parts = buildList {
            p.scheduled?.let { add("SCHEDULED: ${it.format()}") }
            p.deadline?.let { add("DEADLINE: ${it.format()}") }
            p.closed?.let { add("CLOSED: ${it.format()}") }
        }
        return if (parts.isEmpty()) null else parts.joinToString(" ")
    }

    fun writePlanning(doc: OrgDocument, h: OrgHeadline, planning: Planning): String {
        val lines = doc.lines.toMutableList()
        val planningLineIndex = h.lineIndex + 1
        val hadPlanning = planningLineIndex < doc.subtreeEndLine(h) &&
                planningLineIndex < lines.size &&
                isPlanningLine(lines[planningLineIndex])
        val newLine = planningLine(planning)?.let {
            val indent = if (hadPlanning) leadingWhitespace(lines[planningLineIndex]) else metadataIndent(doc, h)
            indent + it
        }
        when {
            hadPlanning && newLine != null -> lines[planningLineIndex] = newLine
            hadPlanning -> lines.removeAt(planningLineIndex)
            newLine != null -> lines.add(planningLineIndex, newLine)
        }
        return lines.joinToString("\n")
    }

    /** Emacs' `org-log-note-headings` state-change note: `- State %-12s from %-12s %t`. */
    fun logStateChangeLine(newState: String, oldState: String, at: OrgTimestamp): String {
        fun pad(s: String) = "\"$s\"".padEnd(12)
        return "- State ${pad(newState)} from ${pad(oldState)} ${at.format()}"
    }

    /**
     * First line right after any planning line: the dedicated active-timestamp
     * line's slot when [h] has no `:PROPERTIES:` drawer ([OrgMutations.setActiveTimestamps]),
     * and where the drawer run starts when there's no such line there.
     */
    fun planningAdjacentStart(doc: OrgDocument, h: OrgHeadline): Int {
        val planningLineIndex = h.lineIndex + 1
        val hasPlanning = planningLineIndex < doc.subtreeEndLine(h) &&
                planningLineIndex < doc.lines.size && isPlanningLine(doc.lines[planningLineIndex])
        return if (hasPlanning) planningLineIndex + 1 else h.lineIndex + 1
    }

    /**
     * First line right after any planning line AND any dedicated active-timestamp
     * line(s) in the canonical slot there: where the drawer run (if any) starts.
     */
    fun drawerScanStart(doc: OrgDocument, h: OrgHeadline): Int {
        val limit = minOf(doc.subtreeEndLine(h), doc.lines.size)
        var cursor = planningAdjacentStart(doc, h)
        while (cursor < limit && isPureActiveTimestampLine(doc.lines[cursor])) {
            cursor++
        }
        return cursor
    }

    /**
     * Line index of [marker]'s own drawer-open line when it is the first drawer
     * in the run starting at [start], skipping any earlier `:PROPERTIES:` /
     * `:LOGBOOK:` drawer. Null when [marker] doesn't open the run.
     */
    fun findDrawerMarker(lines: List<String>, start: Int, end: Int, marker: String): Int? {
        var cursor = start
        while (cursor < end) {
            val trimmed = lines[cursor].trim().uppercase()
            if (trimmed == marker) return cursor
            if (trimmed != ":PROPERTIES:" && trimmed != ":LOGBOOK:") return null
            var i = cursor + 1
            while (i < end && !lines[i].trim().equals(":END:", ignoreCase = true)) i++
            if (i >= end) return null
            cursor = i + 1
        }
        return null
    }

    fun propertyKeyLine(key: String, line: String): Boolean {
        val m = Regex("""^\s*:([^:\s]+):""").find(line) ?: return false
        return m.groupValues[1].equals(key, ignoreCase = true)
    }

    fun replaceLine(doc: OrgDocument, lineIndex: Int, newLine: String): String {
        val lines = doc.lines.toMutableList()
        lines[lineIndex] = newLine
        return lines.joinToString("\n")
    }

    /** True when [line] holds only active `<…>` timestamps (and whitespace). */
    fun isPureActiveTimestampLine(line: String): Boolean =
        parsePureActiveTimestampLine(line).isNotEmpty()

    /**
     * Org only sees a heading's `:PROPERTIES:` drawer when it directly follows
     * the headline or its planning line (`org-get-property-block`), so a
     * dedicated active-timestamp line above it hides every property, `:ID:`
     * included, from Emacs. When the drawer run right after those lines holds a
     * `:PROPERTIES:` drawer, move the lines below the whole run. A
     * `:LOGBOOK:`-only run keeps them above it: Org finds the logbook by
     * searching the entry. [end] is the heading's content end in [lines].
     */
    fun keepPropertiesVisible(lines: MutableList<String>, headingLine: Int, end: Int) {
        var slot = headingLine + 1
        if (slot < end && isPlanningLine(lines[slot])) slot++
        var runEnd = slot
        while (runEnd < end && isPureActiveTimestampLine(lines[runEnd])) runEnd++
        if (runEnd == slot) return
        var cursor = runEnd
        var hasProperties = false
        while (cursor < end) {
            val marker = lines[cursor].trim().uppercase()
            if (marker != ":PROPERTIES:" && marker != ":LOGBOOK:") break
            var close = cursor + 1
            while (close < end && !lines[close].trim().equals(":END:", ignoreCase = true)) close++
            if (close >= end) break
            if (marker == ":PROPERTIES:") hasProperties = true
            cursor = close + 1
        }
        if (!hasProperties) return
        // Removing the run shifts the drawer run up by runLen, so its end is now cursor - runLen.
        val moved = lines.subList(slot, runEnd).toList()
        lines.subList(slot, runEnd).clear()
        lines.addAll(cursor - moved.size, moved)
    }

    private val STARS_PREFIX = Regex("""^(\*+)\s""")
    val STARS_LINE = Regex("""^(\*+)(\s.*)$""")

    /** Re-star every headline line of a detached subtree so its root sits at [targetLevel]. */
    fun relevelSubtree(subtreeLines: List<String>, targetLevel: Int): List<String> {
        val srcLevel = STARS_PREFIX.find(subtreeLines.first())?.groupValues?.get(1)?.length ?: 1
        val shift = targetLevel - srcLevel
        return subtreeLines.map { line ->
            val m = STARS_LINE.matchEntire(line)
            if (m != null) {
                val newLevel = (m.groupValues[1].length + shift).coerceAtLeast(1)
                "*".repeat(newLevel) + m.groupValues[2]
            } else line
        }
    }
}
