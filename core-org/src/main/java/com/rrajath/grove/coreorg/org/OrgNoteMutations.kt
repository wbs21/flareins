// i18n: org syntax written to .org files, never translate
package com.rrajath.grove.coreorg.org

/** Note creation, sibling insertion and paste, split out of [OrgMutations]. */
internal object OrgNoteMutations {

    /** Insert a new child note at the end of [h]'s subtree; returns text + new headline's line. */
    fun newChild(
        doc: OrgDocument,
        h: OrgHeadline,
        title: String,
        options: OrgMutations.NewNoteOptions = OrgMutations.NewNoteOptions(),
    ): Pair<String, Int> = insertNote(doc, doc.subtreeEndLine(h), h.level + 1, title, options)


    /** Append a new top-level note at the end of the file (outline FAB, PRD §5.3). */
    fun newTopLevel(
        doc: OrgDocument,
        title: String,
        options: OrgMutations.NewNoteOptions = OrgMutations.NewNoteOptions(),
    ): Pair<String, Int> = insertNote(doc, doc.lines.size, 1, title, options)


    /**
     * Insert a new note in [parent]'s subtree, or at the file's top level when
     * [parent] is null. [NotePlacement.TOP] makes it the first child (for a file:
     * just above the first heading, below the preface and intro);
     * [NotePlacement.BOTTOM] makes it the last child (for a file: the end).
     */
    fun newNoteIn(
        doc: OrgDocument,
        parent: OrgHeadline?,
        placement: NotePlacement,
        title: String,
        options: OrgMutations.NewNoteOptions = OrgMutations.NewNoteOptions(),
    ): Pair<String, Int> {
        val atLine = when {
            parent == null && placement == NotePlacement.TOP -> doc.preambleEnd
            parent == null -> doc.lines.size
            placement == NotePlacement.TOP -> parent.contentEnd
            else -> doc.subtreeEndLine(parent)
        }
        return insertNote(doc, atLine, (parent?.level ?: 0) + 1, title, options)
    }


    /** Insert a new sibling note immediately above [h] (same level). */
    fun insertSiblingAbove(
        doc: OrgDocument,
        h: OrgHeadline,
        title: String = "",
        options: OrgMutations.NewNoteOptions = OrgMutations.NewNoteOptions(),
    ): Pair<String, Int> = insertNote(doc, h.lineIndex, h.level, title, options)


    /** Insert a new sibling note immediately below [h]'s whole subtree (same level). */
    fun insertSiblingBelow(
        doc: OrgDocument,
        h: OrgHeadline,
        title: String = "",
        options: OrgMutations.NewNoteOptions = OrgMutations.NewNoteOptions(),
    ): Pair<String, Int> = insertNote(doc, doc.subtreeEndLine(h), h.level, title, options)


    private fun insertNote(
        doc: OrgDocument,
        atLine: Int,
        level: Int,
        title: String,
        options: OrgMutations.NewNoteOptions,
    ): Pair<String, Int> {
        val entry = buildList {
            // A blank-title note (created for immediate editing) needs the
            // trailing space so the cursor lands after "* " ready for typing.
            val header = OrgMutationSupport.headlineLine(level, options.keyword, null, title, emptyList())
            add(if (title.isEmpty() && options.keyword == null) "$header " else header)
            if (options.id != null || options.createdAt != null) {
                add(":PROPERTIES:")
                options.id?.let { add(":ID: $it") }
                options.createdAt?.let {
                    add(
                        ":CREATED: " + OrgTimestamp(
                            it.toLocalDate(),
                            time = it.toLocalTime().withSecond(0).withNano(0),
                            active = false,
                        ).format()
                    )
                }
                add(":END:")
            }
            options.body?.takeIf { it.isNotBlank() }?.let { body ->
                body.trimEnd('\n').split("\n").forEach { add(it) }
            }
        }
        // An empty document is a single empty line: replace it instead of
        // stacking the note under a leading blank.
        if (doc.lines.all { it.isEmpty() }) {
            return entry.joinToString("\n") + "\n" to 0
        }
        val lines = doc.lines.toMutableList()
        var insertAt = atLine.coerceIn(0, lines.size)
        if (insertAt == lines.size && lines.isNotEmpty() && lines.last().isEmpty()) insertAt--
        lines.addAll(insertAt, entry)
        return lines.joinToString("\n") to insertAt
    }


    /** Paste a cut/copied subtree as the last child of [h], releveled. */
    fun pasteUnder(doc: OrgDocument, h: OrgHeadline, subtree: String): String {
        val releveled = OrgMutationSupport.relevelSubtree(subtree.trimEnd('\n').split("\n"), h.level + 1)
        val lines = doc.lines.toMutableList()
        var insertAt = doc.subtreeEndLine(h)
        if (insertAt == lines.size && lines.isNotEmpty() && lines.last().isEmpty()) insertAt--
        lines.addAll(insertAt, releveled)
        return lines.joinToString("\n")
    }

}
