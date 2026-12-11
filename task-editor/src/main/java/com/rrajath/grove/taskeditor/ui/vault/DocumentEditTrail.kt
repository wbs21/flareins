package com.rrajath.grove.taskeditor.ui.vault

import com.rrajath.grove.coreorg.org.LineDiff
import com.rrajath.grove.coreorg.org.OrgDocument
import com.rrajath.grove.coreorg.org.OrgHeadline
import com.rrajath.grove.orgeditorui.ui.vault.headlineAtLine

/**
 * One published edit: the document it replaced, the one it published, and
 * [remap], where each heading line of [before] went (null: work it out
 * with a [LineDiff]).
 */
internal class EditStep(
    val before: OrgDocument,
    val after: OrgDocument,
    val remap: ((Int) -> Int?)?,
) {
    private val diff by lazy { LineDiff(before, after) }
    fun heading(line: Int): Int? = if (remap != null) remap(line) else diff.heading(line)
    fun bodyLine(line: Int): Int? = diff.bodyLine(line)
}

/**
 * An edit's view of the document once its turn comes: the live [loaded]
 * state, and the way from the document on screen when it was asked for
 * ([path], through every edit published since) so lines it captured then
 * still name the same headings.
 */
internal class Mutation(
    val loaded: DocumentUiState.Loaded,
    private val path: List<EditStep>,
) {
    /** Where the heading at line [line] of the tap-time document is now; null when it's gone. */
    fun line(line: Int): Int? = path.fold(line as Int?) { l, step -> l?.let(step::heading) }

    fun lines(lines: Set<Int>): Set<Int> = lines.mapNotNullTo(mutableSetOf(), this::line)

    /** [h], as it is in the live document. */
    fun headline(h: OrgHeadline): OrgHeadline? =
        line(h.lineIndex)?.let(loaded.document::headlineAtLine)

    /** A non-heading line (a checklist item) of the tap-time document, followed to the live one. */
    fun bodyLine(line: Int): Int? = path.fold(line as Int?) { l, step -> l?.let(step::bodyLine) }
}

internal fun sameDocument(a: OrgDocument, b: OrgDocument): Boolean = a === b || a.text == b.text

/**
 * The [trail] steps leading from [from] to [to]; null when [to] didn't come
 * from [from] by them.
 */
internal fun pathBetween(trail: List<EditStep>, from: OrgDocument, to: OrgDocument): List<EditStep>? {
    var doc = from
    val path = mutableListOf<EditStep>()
    for (step in trail) {
        if (sameDocument(doc, to)) break
        if (sameDocument(step.before, doc)) {
            path += step
            doc = step.after
        }
    }
    return path.takeIf { sameDocument(doc, to) }
}
