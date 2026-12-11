// i18n: org syntax written to .org files, never translate
package com.rrajath.grove.coreorg.org

/** Region ranges (preface, intro, drawers, blocks) and their save paths, split out of [OrgMutations]. */
internal object OrgRegionMutations {

    fun subtreeText(doc: OrgDocument, h: OrgHeadline): String =
        doc.lines.subList(h.lineIndex, doc.subtreeEndLine(h)).joinToString("\n")


    /**
     * Inclusive line range of the file's preface: the leading run of `#+KEY:` lines
     * (and any blanks between them) after an optional file-level property drawer,
     * up to where the intro begins. Trailing blank lines are excluded so a save
     * can't swallow the separator before the intro or the first heading. Null when
     * the file has no such leading keyword run. The raw region the preface editor
     * scopes itself to.
     */
    fun prefaceRange(doc: OrgDocument): IntRange? {
        if (doc.preambleKeywords.isEmpty()) return null
        val start = fileDrawerRange(doc)?.let { it.last + 1 } ?: 0
        val end = (start until doc.introStart).lastOrNull { doc.lines[it].isNotBlank() }
            ?: return null
        return start..end
    }


    /**
     * Inclusive line range of the file's intro: its heading-less content before the
     * first headline ([OrgDocument.introStart] onward), trailing blank lines excluded
     * so a save leaves the separator before the first heading alone. Null when the
     * file has no intro. The raw region the intro editor scopes itself to.
     */
    fun introRange(doc: OrgDocument): IntRange? {
        if (!doc.hasIntro) return null
        val end = (doc.introStart until doc.preambleEnd).last { doc.lines[it].isNotBlank() }
        return doc.introStart..end
    }


    /**
     * Inclusive line range (drawer markers included) of the leading file-level
     * `:PROPERTIES: … :END:` drawer, or null when there is no such closed drawer
     * at the top of the file. Mirrors [OrgDocument.filePropertyDrawer]'s rules;
     * this is the raw region a drawer editor scopes itself to.
     */
    fun fileDrawerRange(doc: OrgDocument): IntRange? = doc.fileDrawerLineRange


    /**
     * Inclusive line range (drawer markers included) of [h]'s `:PROPERTIES:` or
     * `:LOGBOOK:` drawer ([marker] is the uppercase drawer name, e.g. `":LOGBOOK:"`),
     * or null when [h] has no such closed drawer in the run right after its
     * planning line. The raw region a drawer editor scopes itself to.
     */
    fun headingDrawerRange(doc: OrgDocument, h: OrgHeadline, marker: String): IntRange? {
        val start = OrgMutationSupport.drawerScanStart(doc, h)
        val markerLine = OrgMutationSupport.findDrawerMarker(doc.lines, start, h.bodyStart, marker) ?: return null
        var endLine = markerLine + 1
        while (endLine < doc.lines.size &&
            !doc.lines[endLine].trim().equals(":END:", ignoreCase = true)
        ) {
            endLine++
        }
        if (endLine >= doc.lines.size) return null
        return markerLine..endLine
    }


    /** Raw text of the line [range] (as returned by [fileDrawerRange] / [headingDrawerRange]). */
    fun regionText(doc: OrgDocument, range: IntRange): String =
        doc.lines.subList(range.first, range.last + 1).joinToString("\n")




    private val BLOCK_BEGIN get() = BlockScan.BEGIN
    private val BLOCK_END get() = BlockScan.END


    /** Any standalone `#+KEYWORD:` line ([BlockScan.KEYWORD], as Read mode folds them). */
    private val BLOCK_AFFILIATED get() = BlockScan.KEYWORD


    /**
     * Inclusive line range of the `#+BEGIN_x … #+END_x` block whose `#+BEGIN`
     * line is at or nearest [approxBeginLine], markers included, plus any leading
     * run of affiliated-keyword lines (`#+ATTR_*`, `#+CAPTION:`, `#+NAME:`, …)
     * directly above it — matching what the read-mode drawer folds in. An
     * unterminated block runs to the end of the file.
     *
     * When [approxBeginLine] instead points at a standalone `#+KEYWORD:` run that
     * has no `#+BEGIN` below it, the range is that consecutive keyword run —
     * matching the collapsible keyword block read mode renders for it.
     *
     * Null when the file has no `#+BEGIN` line and no keyword run at the tapped
     * line. The raw region the block editor scopes itself to.
     */
    fun blockRange(doc: OrgDocument, approxBeginLine: Int): IntRange? {
        val lines = doc.lines

        // Standalone keyword run: the tapped line is a `#+KEYWORD:` line whose
        // run isn't immediately followed by a `#+BEGIN` (which would make these
        // the block's affiliated keywords, handled by the `#+BEGIN` path below).
        if (approxBeginLine in lines.indices && BLOCK_AFFILIATED.matches(lines[approxBeginLine])) {
            var s = approxBeginLine
            var e = approxBeginLine
            while (s > 0 && BLOCK_AFFILIATED.matches(lines[s - 1])) s--
            while (e < lines.size - 1 && BLOCK_AFFILIATED.matches(lines[e + 1])) e++
            val foldsIntoBlock = e + 1 < lines.size && BLOCK_BEGIN.containsMatchIn(lines[e + 1])
            if (!foldsIntoBlock) return s..e
        }

        val beginLines = lines.indices.filter { BLOCK_BEGIN.containsMatchIn(lines[it]) }
        if (beginLines.isEmpty()) return null
        // Prefer a `#+BEGIN` at or after the tapped line, then fall back to the
        // nearest one either side (an external edit may have shifted things).
        val begin = beginLines.filter { it >= approxBeginLine }.minByOrNull { it - approxBeginLine }
            ?: beginLines.minByOrNull { kotlin.math.abs(it - approxBeginLine) }!!
        val kind = BLOCK_BEGIN.find(lines[begin])!!.groupValues[1]
        var end = begin + 1
        while (end < lines.size) {
            val m = BLOCK_END.find(lines[end])
            if (m != null && m.groupValues[1].equals(kind, ignoreCase = true)) break
            end++
        }
        if (end >= lines.size) end = lines.size - 1
        var start = begin
        while (start > 0 && BLOCK_AFFILIATED.matches(lines[start - 1])) start--
        return start..end
    }


    /** Replace the line [range] with [newText] (a scoped drawer editor's save path). */
    fun replaceLines(doc: OrgDocument, range: IntRange, newText: String): String {
        val lines = doc.lines.toMutableList()
        repeat(range.last - range.first + 1) { lines.removeAt(range.first) }
        lines.addAll(range.first, newText.trimEnd('\n').split("\n"))
        return lines.joinToString("\n")
    }


    /**
     * Insert a blank top-level heading (`* `) directly above the file's
     * heading-less content ([OrgDocument.introStart]) so that content
     * becomes the new heading's body. `#+KEY:` lines and any leading property
     * drawer stay above it. Returns the new text and the new heading's line
     * index. Caller should have checked [OrgDocument.hasIntro].
     */
    fun wrapIntroInHeading(doc: OrgDocument): Pair<String, Int> {
        val at = doc.introStart
        val lines = doc.lines.toMutableList()
        lines.add(at, "* ")
        return lines.joinToString("\n") to at
    }

}
