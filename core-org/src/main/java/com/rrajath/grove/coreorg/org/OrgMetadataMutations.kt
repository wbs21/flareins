// i18n: org syntax written to .org files, never translate
package com.rrajath.grove.coreorg.org

/** LOGBOOK entries and property drawers, split out of [OrgMutations]. */
internal object OrgMetadataMutations {

    /**
     * Prepend [entry] to [h]'s `:LOGBOOK:` drawer (newest first, matching
     * Emacs' default `org-log-states-order-reversed`), creating the drawer
     * right after `:PROPERTIES:` (or at the top of the drawer run if there
     * isn't one) when it doesn't exist yet.
     */
    fun appendLogbookEntry(doc: OrgDocument, h: OrgHeadline, entry: String): String {
        val lines = doc.lines.toMutableList()
        val start = OrgMutationSupport.drawerScanStart(doc, h)
        val logbookMarker = OrgMutationSupport.findDrawerMarker(lines, start, h.bodyStart, ":LOGBOOK:")
        if (logbookMarker != null) {
            lines.add(logbookMarker + 1, OrgMutationSupport.leadingWhitespace(lines[logbookMarker]) + entry)
        } else {
            val propertiesMarker = OrgMutationSupport.findDrawerMarker(lines, start, h.bodyStart, ":PROPERTIES:")
            val insertAt = if (propertiesMarker != null) {
                var end = propertiesMarker + 1
                while (!lines[end].trim().equals(":END:", ignoreCase = true)) end++
                end + 1
            } else start
            val indent = OrgMutationSupport.metadataIndent(doc, h)
            lines.addAll(insertAt, listOf(":LOGBOOK:", entry, ":END:").map { indent + it })
        }
        return lines.joinToString("\n")
    }

    /**
     * Add a free-text note to [h]'s `:LOGBOOK:` drawer (org's `C-c C-z`), creating
     * the drawer if it doesn't exist yet. Placed above the most recently added
     * note but below any other drawer entries (state-change lines, clock
     * entries, ...), i.e. right before the first existing "Note taken on" line,
     * or at the very end of the drawer (before `:END:`) when there isn't one, so
     * a run of notes reads newest-first while staying a single contiguous block
     * after the drawer's history.
     */
    fun appendLogbookNote(doc: OrgDocument, h: OrgHeadline, note: String, at: OrgTimestamp): String {
        val rawEntry = listOf("- Note taken on ${at.format()} \\\\") +
                note.trim('\n').split("\n").map { "  $it" }
        val lines = doc.lines.toMutableList()
        val start = OrgMutationSupport.drawerScanStart(doc, h)
        val logbookMarker = OrgMutationSupport.findDrawerMarker(lines, start, h.bodyStart, ":LOGBOOK:")
        if (logbookMarker != null) {
            var end = logbookMarker + 1
            while (!lines[end].trim().equals(":END:", ignoreCase = true)) end++
            val firstNoteLine = (logbookMarker + 1 until end)
                .firstOrNull { lines[it].trim().startsWith("- Note taken on", ignoreCase = true) }
            val indent = OrgMutationSupport.leadingWhitespace(lines[logbookMarker])
            lines.addAll(firstNoteLine ?: end, rawEntry.map { indent + it })
        } else {
            val propertiesMarker = OrgMutationSupport.findDrawerMarker(lines, start, h.bodyStart, ":PROPERTIES:")
            val insertAt = if (propertiesMarker != null) {
                var end = propertiesMarker + 1
                while (!lines[end].trim().equals(":END:", ignoreCase = true)) end++
                end + 1
            } else start
            val indent = OrgMutationSupport.metadataIndent(doc, h)
            lines.addAll(insertAt, (listOf(":LOGBOOK:") + rawEntry + listOf(":END:")).map { indent + it })
        }
        return lines.joinToString("\n")
    }

    /**
     * Set [key] to [value] in [h]'s `:PROPERTIES:` drawer, replacing an
     * existing entry for that key or inserting a new one, creating the
     * drawer at the top of the drawer run if it doesn't exist yet. A dedicated
     * active-timestamp line above the drawer run then moves below it
     * ([OrgMutationSupport.keepPropertiesVisible]), which also repairs files
     * written that way before 1.18.0.
     */
    fun upsertProperty(doc: OrgDocument, h: OrgHeadline, key: String, value: String): String {
        val lines = doc.lines.toMutableList()
        val start = OrgMutationSupport.drawerScanStart(doc, h)
        val propertiesMarker = OrgMutationSupport.findDrawerMarker(lines, start, h.bodyStart, ":PROPERTIES:")
        val newLine = ":$key: $value"
        if (propertiesMarker != null) {
            var end = propertiesMarker + 1
            while (!lines[end].trim().equals(":END:", ignoreCase = true)) end++
            val existing = (propertiesMarker + 1 until end).firstOrNull { OrgMutationSupport.propertyKeyLine(key, lines[it]) }
            if (existing != null) {
                lines[existing] = OrgMutationSupport.leadingWhitespace(lines[existing]) + newLine
            } else {
                lines.add(end, OrgMutationSupport.leadingWhitespace(lines[propertiesMarker]) + newLine)
            }
        } else {
            val indent = OrgMutationSupport.metadataIndent(doc, h)
            lines.addAll(start, listOf(":PROPERTIES:", newLine, ":END:").map { indent + it })
        }
        OrgMutationSupport.keepPropertiesVisible(lines, h.lineIndex, h.contentEnd + lines.size - doc.lines.size)
        return lines.joinToString("\n")
    }

    /**
     * Set [key] to [value] in the file-level `:PROPERTIES:` drawer (the one
     * [OrgDocument.filePropertyDrawer] reads), replacing an existing entry for
     * that key or adding one before `:END:`. Creates the drawer above any
     * `#+TITLE:` lines when the file has none: on line 0, or below leading
     * comment lines such as an Emacs `# -*- … -*-` header ([OrgDocument.fileDrawerSlot]).
     */
    fun upsertFileProperty(doc: OrgDocument, key: String, value: String): String {
        val lines = doc.lines.toMutableList()
        val newLine = ":$key: $value"
        val range = doc.fileDrawerLineRange
        if (range != null) {
            val existing = (range.first + 1 until range.last).firstOrNull { OrgMutationSupport.propertyKeyLine(key, lines[it]) }
            if (existing != null) {
                lines[existing] = OrgMutationSupport.leadingWhitespace(lines[existing]) + newLine
            } else {
                lines.add(range.last, newLine)
            }
        } else {
            lines.addAll(doc.fileDrawerSlot, listOf(":PROPERTIES:", newLine, ":END:"))
        }
        return lines.joinToString("\n")
    }
}
