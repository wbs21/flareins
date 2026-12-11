// i18n: org syntax written to .org files, never translate
package com.rrajath.grove.coreorg.org

/** Subtree structure edits, bulk operations, refile and lift, split out of [OrgMutations]. */
internal object OrgStructureMutations {

    fun deleteSubtree(doc: OrgDocument, h: OrgHeadline): String {
        val lines = doc.lines.toMutableList()
        val end = ownedEnd(doc, h)
        repeat(end - h.lineIndex) { lines.removeAt(h.lineIndex) }
        if (end == doc.lines.size && h.lineIndex > 0) lines.add("")
        return lines.joinToString("\n")
    }


    /**
     * [OrgDocument.subtreeEndLine], minus the file's final newline. For the last
     * subtree of a file that ends in a newline, the parse's last "line" is the
     * empty string after it: the file's terminator, which no heading owns. A
     * delete or move that took it along would leave the file without a final
     * newline, or move the newline into the middle of the file. In a file
     * without one, the last subtree runs to the end, and removing it must leave
     * the line above it terminated, as `org-cut-subtree` does.
     */
    private fun ownedEnd(doc: OrgDocument, h: OrgHeadline): Int {
        val end = doc.subtreeEndLine(h)
        return if (end == doc.lines.size && end - 1 > h.lineIndex && doc.lines.last().isEmpty()) end - 1 else end
    }


    /**
     * Replace [h]'s whole subtree with [newText] (the editor's save path).
     *
     * The subtree's trailing blank lines (the separator before the next heading,
     * or the file's final newline) are kept verbatim unless [newText] ends in
     * more of them, so an edit never swallows the gap before the next heading.
     */
    fun replaceSubtree(doc: OrgDocument, h: OrgHeadline, newText: String): String =
        replaceSpan(doc, h.lineIndex, doc.subtreeEndLine(h), newText).first


    /**
     * Replace lines [start, end) with [newText], keeping the span's trailing blank
     * lines the same way [replaceSubtree] does. Returns the new file text and how
     * many lines the replacement occupies, so the editor can replace exactly those
     * lines on its next save (its buffer may no longer be a single subtree).
     */
    fun replaceSpan(doc: OrgDocument, start: Int, end: Int, newText: String): Pair<String, Int> {
        val lines = doc.lines.toMutableList()
        val oldTrailing = lines.subList(start, end).takeLastWhile { it.isBlank() }.toList()
        val newLines = newText.split("\n")
        val newTrailing = newLines.takeLastWhile { it.isBlank() }
        val content = newLines.dropLast(newTrailing.size).ifEmpty { listOf("") }
        val trailing = if (newTrailing.size > oldTrailing.size) newTrailing else oldTrailing
        val written = content + trailing
        repeat(end - start) { lines.removeAt(start) }
        lines.addAll(start, written)
        return lines.joinToString("\n") to written.size
    }


    /**
     * Swap [h]'s subtree with its previous (delta=-1) or next (+1) sibling.
     * Returns the new text plus [h]'s new lineIndex, or null at an edge.
     */
    fun moveSubtree(doc: OrgDocument, h: OrgHeadline, delta: Int): Pair<String, Int>? {
        val siblings = siblingsOf(doc, h)
        val idx = siblings.indexOfFirst { it.lineIndex == h.lineIndex }
        val other = siblings.getOrNull(idx + delta) ?: return null

        val (first, second) = if (other.lineIndex < h.lineIndex) other to h else h to other
        val lines = doc.lines
        val firstEnd = ownedEnd(doc, first)
        val secondEnd = ownedEnd(doc, second)
        val rebuilt = lines.subList(0, first.lineIndex) +
                lines.subList(second.lineIndex, secondEnd) +
                lines.subList(firstEnd, second.lineIndex) +
                lines.subList(first.lineIndex, firstEnd) +
                lines.subList(secondEnd, lines.size)
        val newLine = if (other.lineIndex < h.lineIndex) {
            first.lineIndex // moved up: h now starts where the previous sibling did
        } else {
            // moved down: everything between h's old start and the next
            // sibling's subtree end now sits in front of h
            first.lineIndex + (secondEnd - firstEnd)
        }
        return rebuilt.joinToString("\n") to newLine
    }


    /**
     * Shift [h] and its entire subtree one level shallower.
     * Returns null when [h] is already at level 1.
     */
    fun promoteSubtree(doc: OrgDocument, h: OrgHeadline): String? {
        if (h.level == 1) return null
        return shiftSubtreeLevels(doc, h, -1)
    }


    /**
     * Shift [h] and its entire subtree one level deeper. Returns null when
     * [h] has no previous same-level sibling to become its parent (demoting
     * would create an orphaned level jump).
     */
    fun demoteSubtree(doc: OrgDocument, h: OrgHeadline): String? {
        val siblings = siblingsOf(doc, h)
        val idx = siblings.indexOfFirst { it.lineIndex == h.lineIndex }
        if (idx <= 0) return null
        return shiftSubtreeLevels(doc, h, +1)
    }


    /**
     * Run [op] on each heading starting at one of [lines], one heading at a time,
     * re-parsing in between so every step sees the previous step's result.
     *
     * A selected heading inside another selected heading's subtree rides along
     * with that ancestor rather than being acted on again (a promote would
     * otherwise shift it twice). Moves go in the direction of travel (top-down
     * for up, bottom-up for down) and never swap two selected siblings with each
     * other, so a run of adjacent selected siblings moves as a block and stops
     * as a block. Demote likewise never nests a selected heading under a selected
     * previous sibling, so a block whose first heading can't demote stays put
     * whole. Returns null when [op] applied to none of them.
     */
    fun applyToEach(doc: OrgDocument, lines: Set<Int>, op: OrgMutations.StructureOp): OrgMutations.BulkEdit? {
        val roots = selectedRoots(doc, lines)
        val ordered = roots.map { it.lineIndex }.sorted()
            .let { if (op == OrgMutations.StructureOp.MOVE_DOWN) it.reversed() else it }

        var cur = doc
        var remap: (Int) -> Int? = { it }
        var applied = 0
        for (original in ordered) {
            val line = remap(original) ?: continue
            val h = cur.headlines.firstOrNull { it.lineIndex == line } ?: continue
            val step: Pair<String, (Int) -> Int?> = when (op) {
                OrgMutations.StructureOp.PROMOTE -> promoteSubtree(cur, h)?.let { it to { l: Int -> l } }
                OrgMutations.StructureOp.DEMOTE -> {
                    val siblings = siblingsOf(cur, h)
                    val previous = siblings.getOrNull(siblings.indexOfFirst { it.lineIndex == h.lineIndex } - 1)
                    val selectedNow = ordered.mapNotNull(remap).toSet()
                    if (previous != null && previous.lineIndex in selectedNow) null
                    else demoteSubtree(cur, h)?.let { it to { l: Int -> l } }
                }
                OrgMutations.StructureOp.DELETE -> {
                    val start = h.lineIndex
                    val end = ownedEnd(cur, h)
                    deleteSubtree(cur, h) to { l: Int ->
                        when {
                            l < start -> l
                            l < end -> null
                            else -> l - (end - start)
                        }
                    }
                }
                OrgMutations.StructureOp.MOVE_UP, OrgMutations.StructureOp.MOVE_DOWN -> {
                    val delta = if (op == OrgMutations.StructureOp.MOVE_UP) -1 else +1
                    val selectedNow = ordered.mapNotNull(remap).toSet()
                    moveTracked(cur, h, delta, selectedNow)
                }
            } ?: continue
            cur = OrgParser.parse(step.first, doc.keywords)
            val previous = remap
            remap = { l -> previous(l)?.let(step.second) }
            applied++
        }
        if (applied == 0) return null
        return OrgMutations.BulkEdit(cur.text, cur, applied, roots.size, remap)
    }


    /**
     * Insert [subtree] into [doc], releveled: as the last child of [target],
     * or appended at the end of the file at level 1 when [target] is null.
     * Returns the new text plus the inserted root's lineIndex.
     */
    fun refileInsert(doc: OrgDocument, target: OrgHeadline?, subtree: String): Pair<String, Int> =
        insertReleveled(doc, target, OrgMutationSupport.relevelSubtree(subtree.trimEnd('\n').split("\n"), (target?.level ?: 0) + 1))


    /** [refileInsert] for subtree lines already releveled to sit under [target]. */
    private fun insertReleveled(doc: OrgDocument, target: OrgHeadline?, releveled: List<String>): Pair<String, Int> {
        if (target == null && doc.lines.all { it.isEmpty() }) {
            return releveled.joinToString("\n") + "\n" to 0
        }
        val lines = doc.lines.toMutableList()
        var insertAt = target?.let { doc.subtreeEndLine(it) } ?: lines.size
        if (insertAt == lines.size && lines.isNotEmpty() && lines.last().isEmpty()) insertAt--
        lines.addAll(insertAt, releveled)
        return lines.joinToString("\n") to insertAt
    }


    /**
     * Refile [source]'s subtree within the same document, under the headline
     * starting at [targetLine] (or to the top level when null). One text
     * pipeline: the target's line is re-resolved after the delete so stale
     * indexes can't corrupt the file. Returns null when [targetLine] falls
     * inside [source]'s own subtree or no longer resolves to a headline.
     * [prepare] may adjust the subtree text for the document it goes into and
     * the heading it goes under (e.g. pin an inherited `:DIR:`).
     */
    fun refileWithinFile(
        doc: OrgDocument,
        source: OrgHeadline,
        targetLine: Int?,
        prepare: (subtree: String, into: OrgDocument, target: OrgHeadline?) -> String = { s, _, _ -> s },
    ): Pair<String, Int>? {
        val sourceEnd = doc.subtreeEndLine(source)
        if (targetLine != null && targetLine in source.lineIndex until sourceEnd) return null
        val subtree = OrgRegionMutations.subtreeText(doc, source)
        val redoc = OrgParser.parse(deleteSubtree(doc, source), doc.keywords)
        val target = targetLine?.let { line ->
            val adjusted = if (line > source.lineIndex) line - (sourceEnd - source.lineIndex) else line
            redoc.headlines.firstOrNull { it.lineIndex == adjusted } ?: return null
        }
        return refileInsert(redoc, target, prepare(subtree, redoc, target))
    }


    /**
     * The headings at [lines] that aren't inside another one's subtree, in
     * document order: a selected heading under a selected ancestor travels with
     * that ancestor's subtree in any subtree operation.
     */
    fun selectedRoots(doc: OrgDocument, lines: Set<Int>): List<OrgHeadline> {
        val selected = doc.headlines.filter { it.lineIndex in lines }
        return selected.filter { h ->
            selected.none { o -> o.lineIndex < h.lineIndex && h.lineIndex < doc.subtreeEndLine(o) }
        }
    }


    fun liftSubtrees(doc: OrgDocument, lines: Set<Int>): OrgMutations.LiftedSubtrees {
        val roots = selectedRoots(doc, lines)
        val ranges = roots.map { it.lineIndex until ownedEnd(doc, it) }
        val kept = doc.lines.filterIndexed { i, _ -> ranges.none { i in it } }.let { kept ->
            // As in deleteSubtree: the line above a lifted unterminated last subtree keeps its terminator.
            if (ranges.any { it.last == doc.lines.size - 1 && it.first > 0 }) kept + "" else kept
        }
        return OrgMutations.LiftedSubtrees(
            doc = OrgParser.parse(kept.joinToString("\n"), doc.keywords),
            subtrees = roots.map { OrgRegionMutations.subtreeText(doc, it) },
            remap = { l ->
                if (ranges.any { l in it }) null
                else l - ranges.filter { it.last < l }.sumOf { it.last - it.first + 1 }
            },
        )
    }


    /**
     * Insert each of [subtrees], in order, as the last children of the heading
     * at [targetLine] in [doc] (appended at level 1 when null). Every insert
     * lands right after the previous one, so they go in as one block with a
     * single parse. Null when [targetLine] isn't a heading.
     */
    fun insertEach(doc: OrgDocument, targetLine: Int?, subtrees: List<String>): OrgDocument? {
        val target = targetLine?.let { line -> doc.headlines.firstOrNull { it.lineIndex == line } ?: return null }
        if (subtrees.isEmpty()) return doc
        val level = (target?.level ?: 0) + 1
        val block = subtrees.flatMap { OrgMutationSupport.relevelSubtree(it.trimEnd('\n').split("\n"), level) }
        return OrgParser.parse(insertReleveled(doc, target, block).first, doc.keywords)
    }


    /**
     * [refileWithinFile] for the headings at [lines] at once: their subtrees end
     * up under the heading at [targetLine] (or the top level) in their original
     * order. Null when [targetLine] lies inside one of the subtrees being moved.
     * [prepare] may adjust each subtree (by its index in [selectedRoots]) for
     * the document it goes into and the heading it goes under.
     */
    fun refileEachWithinFile(
        doc: OrgDocument,
        lines: Set<Int>,
        targetLine: Int?,
        prepare: (index: Int, subtree: String, into: OrgDocument, target: OrgHeadline?) -> String = { _, s, _, _ -> s },
    ): OrgDocument? {
        val lifted = liftSubtrees(doc, lines)
        val target = targetLine?.let { lifted.remap(it) ?: return null }
        val targetHeading = target?.let { t -> lifted.doc.headlines.firstOrNull { it.lineIndex == t } }
        return insertEach(lifted.doc, target, lifted.subtrees.mapIndexed { i, st -> prepare(i, st, lifted.doc, targetHeading) })
    }


    /**
     * Apply [edit] to each heading starting at one of [lines], for edits confined
     * to a heading's own section that never add or remove headings (keyword,
     * priority, tags, planning, drawers). [edit] gets a document holding just
     * that heading's section (see below), never the whole file, so it must not
     * look past the section. [edit] returns null to leave a heading as it is. [OrgMutations.BulkEdit.remap] carries any heading line of
     * [doc] to that heading's line now; other lines map to null. Returns null
     * when no heading changed.
     */
    fun editEach(doc: OrgDocument, lines: Set<Int>, edit: (OrgDocument, OrgHeadline) -> String?): OrgMutations.BulkEdit? {
        val targets = doc.headlines.filter { it.lineIndex in lines }
        // Each edit only reads and writes its heading's own section, so it runs
        // on a small document of just that section and the result is spliced
        // back: one full parse for the batch instead of one per heading. The
        // section is led by the heading line + first metadata line of the first
        // other heading that has metadata, which is all [metadataIndent] reads
        // outside the section, so new drawers get the file's indent as before.
        val exemplars = doc.headlines.asSequence()
            .mapNotNull { h -> OrgMutationSupport.firstMetadataLine(doc, h)?.let { h to it } }
            .take(2)
            .toList()
        val out = ArrayList<String>(doc.lines.size + targets.size * 4)
        var copied = 0
        var applied = 0
        for (h in targets) {
            val lead = exemplars.firstOrNull { it.first.lineIndex != h.lineIndex }
                ?.let { (other, metadataLine) -> doc.lines.subList(other.lineIndex, metadataLine + 1) }
                .orEmpty()
            val section = OrgParser.parse(
                (lead + doc.lines.subList(h.lineIndex, h.contentEnd)).joinToString("\n"), doc.keywords,
            )
            val text = edit(section, section.headlines.last())?.takeIf { it != section.text } ?: continue
            val edited = text.split("\n")
            // An edit that reached outside its section can't be spliced.
            if (edited.size < lead.size || edited.subList(0, lead.size) != lead) {
                return editEachReparsing(doc, targets, edit)
            }
            out.addAll(doc.lines.subList(copied, h.lineIndex))
            out.addAll(edited.subList(lead.size, edited.size))
            copied = h.contentEnd
            applied++
        }
        if (applied == 0) return null
        out.addAll(doc.lines.subList(copied, doc.lines.size))
        return bulkEdit(doc, OrgParser.parse(out.joinToString("\n"), doc.keywords), applied, targets.size)
    }


    /** [editEach] the slow way: bottom-up, re-parsing the whole document after each edit. */
    private fun editEachReparsing(
        doc: OrgDocument,
        targets: List<OrgHeadline>,
        edit: (OrgDocument, OrgHeadline) -> String?,
    ): OrgMutations.BulkEdit? {
        var cur = doc
        var applied = 0
        for (target in targets.sortedByDescending { it.lineIndex }) {
            val h = cur.headlines.getOrNull(target.index) ?: continue
            val text = edit(cur, h)?.takeIf { it != cur.text } ?: continue
            cur = OrgParser.parse(text, doc.keywords)
            applied++
        }
        if (applied == 0) return null
        return bulkEdit(doc, cur, applied, targets.size)
    }


    private fun bulkEdit(doc: OrgDocument, final: OrgDocument, applied: Int, attempted: Int): OrgMutations.BulkEdit {
        val indexByLine = doc.headlines.associate { it.lineIndex to it.index }
        return OrgMutations.BulkEdit(final.text, final, applied, attempted) { l ->
            indexByLine[l]?.let { final.headlines.getOrNull(it)?.lineIndex }
        }
    }


    /**
     * [moveSubtree], plus where each line of [doc] lands afterwards. Null at an
     * edge or when the sibling to swap with is in [selected].
     */
    private fun moveTracked(
        doc: OrgDocument,
        h: OrgHeadline,
        delta: Int,
        selected: Set<Int>,
    ): Pair<String, (Int) -> Int?>? {
        val siblings = siblingsOf(doc, h)
        val other = siblings.getOrNull(siblings.indexOfFirst { it.lineIndex == h.lineIndex } + delta) ?: return null
        if (other.lineIndex in selected) return null
        val first = if (other.lineIndex < h.lineIndex) other else h
        val second = if (other.lineIndex < h.lineIndex) h else other
        val f = first.lineIndex
        val fe = ownedEnd(doc, first)
        val s = second.lineIndex
        val se = ownedEnd(doc, second)
        val (text, _) = moveSubtree(doc, h, delta) ?: return null
        // The swap rebuilds [f, se) as second ++ gap ++ first.
        return text to { l: Int ->
            when (l) {
                in s until se -> f + (l - s)
                in fe until s -> f + (se - s) + (l - fe)
                in f until fe -> f + (se - fe) + (l - f)
                else -> l
            }
        }
    }


    private fun siblingsOf(doc: OrgDocument, h: OrgHeadline): List<OrgHeadline> =
        doc.parent(h)?.let { doc.directChildren(it) }
            ?: doc.headlines.filter { it.level == h.level && doc.parent(it) == null }


    /**
     * Re-star [h]'s subtree by [delta] using the parsed headline positions,
     * so literal star lines inside blocks are never touched.
     */
    private fun shiftSubtreeLevels(doc: OrgDocument, h: OrgHeadline, delta: Int): String {
        val end = doc.subtreeEndLine(h)
        val headlineLines = doc.headlines
            .filter { it.lineIndex in h.lineIndex until end }
            .associateBy { it.lineIndex }
        val lines = doc.lines.mapIndexed { i, line ->
            val head = headlineLines[i] ?: return@mapIndexed line
            val m = OrgMutationSupport.STARS_LINE.matchEntire(line) ?: return@mapIndexed line
            "*".repeat((head.level + delta).coerceAtLeast(1)) + m.groupValues[2]
        }
        return lines.joinToString("\n")
    }

}
