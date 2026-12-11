// i18n: org syntax written to .org files, never translate
package com.rrajath.grove.coreorg.org

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/** Where a new note lands among its siblings: first child or last child. */
enum class NotePlacement(val storageKey: String) {
    TOP("top"),
    BOTTOM("bottom");

    companion object {
        /** Unknown or missing values fall back to [BOTTOM], the long-standing behavior. */
        fun fromStorage(key: String?): NotePlacement = entries.firstOrNull { it.storageKey == key } ?: BOTTOM
    }
}

/**
 * Span edits on a document's text. Every function returns the new full text;
 * only the lines belonging to the edit are touched: the rest of the file is
 * preserved byte-for-byte (the lossless-parser invariant).
 */
object OrgMutations {

    data class NewNoteOptions(
        val keyword: String? = null,
        /** Adds an :ID: property (caller supplies the UUID; pure function). */
        val id: String? = null,
        /** Adds a :CREATED: inactive timestamp. */
        val createdAt: LocalDateTime? = null,
        /** Body text placed under the heading (after any properties drawer). */
        val body: String? = null,
    )

    /**
     * What [clockIn] wrote: [text] is the new file, and [stateOnlyChanged] says
     * a clock already ran on the heading, so only its state switched.
     */
    data class ClockInResult(val text: String, val stateOnlyChanged: Boolean)

    /** A structural outline edit that [applyToEach] can run on several headings at once. */
    enum class StructureOp { MOVE_UP, MOVE_DOWN, PROMOTE, DEMOTE, DELETE }

    /**
     * Result of [applyToEach]: the final text and parse, how many headings the op
     * was [applied] to out of [attempted], and [remap], which carries a line index
     * of the original document to where that line sits now (null once deleted).
     */
    class BulkEdit(
        val text: String,
        val doc: OrgDocument,
        val applied: Int,
        val attempted: Int,
        val remap: (Int) -> Int?,
    )

    /**
     * [doc] with the subtrees of [selectedRoots] lifted out: what's left, the
     * lifted subtree texts in document order, and [remap], which carries a line
     * of [doc] to its line in what's left (null inside a lifted subtree).
     */
    class LiftedSubtrees(val doc: OrgDocument, val subtrees: List<String>, val remap: (Int) -> Int?)

    // --- helpers ---

    fun headlineLine(
        level: Int,
        keyword: String?,
        priority: Char?,
        title: String,
        tags: List<String>,
    ): String = OrgMutationSupport.headlineLine(level, keyword, priority, title, tags)

    // --- checklist edits ---

    fun toggleCheckboxDone(doc: OrgDocument, lineIndex: Int): String? =
        OrgChecklistMutations.toggleCheckboxDone(doc, lineIndex)

    fun toggleCheckboxProgress(doc: OrgDocument, lineIndex: Int): String? =
        OrgChecklistMutations.toggleCheckboxProgress(doc, lineIndex)

    // --- drawers and properties ---

    fun appendLogbookEntry(doc: OrgDocument, h: OrgHeadline, entry: String): String =
        OrgMetadataMutations.appendLogbookEntry(doc, h, entry)

    fun appendLogbookNote(doc: OrgDocument, h: OrgHeadline, note: String, at: OrgTimestamp): String =
        OrgMetadataMutations.appendLogbookNote(doc, h, note, at)

    fun upsertProperty(doc: OrgDocument, h: OrgHeadline, key: String, value: String): String =
        OrgMetadataMutations.upsertProperty(doc, h, key, value)

    fun upsertFileProperty(doc: OrgDocument, key: String, value: String): String =
        OrgMetadataMutations.upsertFileProperty(doc, key, value)

    // --- clocking ---

    fun clockIn(doc: OrgDocument, h: OrgHeadline, now: LocalDateTime, switchTo: String? = null): ClockInResult? =
        OrgClockMutations.clockIn(doc, h, now, switchTo)

    fun clockOut(
        doc: OrgDocument,
        h: OrgHeadline,
        now: LocalDateTime,
        removeZero: Boolean,
        start: LocalDateTime? = null,
        zone: ZoneId = ZoneId.systemDefault(),
    ): String? = OrgClockMutations.clockOut(doc, h, now, removeZero, start, zone)

    fun cancelClock(doc: OrgDocument, h: OrgHeadline, start: LocalDateTime? = null): String? =
        OrgClockMutations.cancelClock(doc, h, start)

    // --- headline and planning edits ---

    fun setKeyword(doc: OrgDocument, h: OrgHeadline, keyword: String?): String =
        OrgPlanningMutations.setKeyword(doc, h, keyword)

    fun setPriority(doc: OrgDocument, h: OrgHeadline, priority: Char?): String =
        OrgPlanningMutations.setPriority(doc, h, priority)

    fun setTags(doc: OrgDocument, h: OrgHeadline, tags: List<String>): String =
        OrgPlanningMutations.setTags(doc, h, tags)

    fun setScheduled(doc: OrgDocument, h: OrgHeadline, ts: OrgTimestamp?): String =
        OrgPlanningMutations.setScheduled(doc, h, ts)

    fun setDeadline(doc: OrgDocument, h: OrgHeadline, ts: OrgTimestamp?): String =
        OrgPlanningMutations.setDeadline(doc, h, ts)

    fun setPlanningDates(
        doc: OrgDocument,
        h: OrgHeadline,
        scheduled: OrgTimestamp?,
        deadline: OrgTimestamp?,
    ): String = OrgPlanningMutations.setPlanningDates(doc, h, scheduled, deadline)

    fun setActiveTimestamps(doc: OrgDocument, h: OrgHeadline, stamps: List<OrgTimestamp>): String =
        OrgPlanningMutations.setActiveTimestamps(doc, h, stamps)

    fun setPlanningAndActiveTimestamps(
        doc: OrgDocument,
        h: OrgHeadline,
        scheduled: OrgTimestamp?,
        deadline: OrgTimestamp?,
        active: List<OrgTimestamp>,
    ): String = OrgPlanningMutations.setPlanningAndActiveTimestamps(doc, h, scheduled, deadline, active)

    fun advanceActiveTimestamp(
        doc: OrgDocument,
        h: OrgHeadline,
        date: LocalDate,
        now: LocalDateTime,
    ): String? = OrgPlanningMutations.advanceActiveTimestamp(doc, h, date, now)

    fun isRepeating(doc: OrgDocument, h: OrgHeadline): Boolean =
        OrgPlanningMutations.isRepeating(doc, h)

    fun advanceRepeatingPlanning(
        doc: OrgDocument,
        h: OrgHeadline,
        kind: PlanningKind,
        now: LocalDateTime,
    ): String? = OrgPlanningMutations.advanceRepeatingPlanning(doc, h, kind, now)

    fun markDone(
        doc: OrgDocument,
        h: OrgHeadline,
        doneKeyword: String,
        now: LocalDateTime,
        clock: ClockOutPolicy = ClockOutPolicy(),
    ): String = OrgPlanningMutations.markDone(doc, h, doneKeyword, now, clock)

    fun reopen(doc: OrgDocument, h: OrgHeadline, activeKeyword: String?): String =
        OrgPlanningMutations.reopen(doc, h, activeKeyword)

    fun changeKeyword(
        doc: OrgDocument,
        h: OrgHeadline,
        newKeyword: String?,
        keywords: OrgKeywords,
        now: LocalDateTime,
        clock: ClockOutPolicy = ClockOutPolicy(),
    ): String = OrgPlanningMutations.changeKeyword(doc, h, newKeyword, keywords, now, clock)

    // --- region ranges ---

    fun subtreeText(doc: OrgDocument, h: OrgHeadline): String =
        OrgRegionMutations.subtreeText(doc, h)

    fun prefaceRange(doc: OrgDocument): IntRange? = OrgRegionMutations.prefaceRange(doc)

    fun introRange(doc: OrgDocument): IntRange? = OrgRegionMutations.introRange(doc)

    fun fileDrawerRange(doc: OrgDocument): IntRange? = OrgRegionMutations.fileDrawerRange(doc)

    fun headingDrawerRange(doc: OrgDocument, h: OrgHeadline, marker: String): IntRange? =
        OrgRegionMutations.headingDrawerRange(doc, h, marker)

    fun regionText(doc: OrgDocument, range: IntRange): String =
        OrgRegionMutations.regionText(doc, range)

    fun blockRange(doc: OrgDocument, approxBeginLine: Int): IntRange? =
        OrgRegionMutations.blockRange(doc, approxBeginLine)

    fun replaceLines(doc: OrgDocument, range: IntRange, newText: String): String =
        OrgRegionMutations.replaceLines(doc, range, newText)

    fun wrapIntroInHeading(doc: OrgDocument): Pair<String, Int> =
        OrgRegionMutations.wrapIntroInHeading(doc)

    fun deleteSubtree(doc: OrgDocument, h: OrgHeadline): String =
        OrgStructureMutations.deleteSubtree(doc, h)

    fun replaceSubtree(doc: OrgDocument, h: OrgHeadline, newText: String): String =
        OrgStructureMutations.replaceSubtree(doc, h, newText)

    fun replaceSpan(doc: OrgDocument, start: Int, end: Int, newText: String): Pair<String, Int> =
        OrgStructureMutations.replaceSpan(doc, start, end, newText)

    fun moveSubtree(doc: OrgDocument, h: OrgHeadline, delta: Int): Pair<String, Int>? =
        OrgStructureMutations.moveSubtree(doc, h, delta)

    fun promoteSubtree(doc: OrgDocument, h: OrgHeadline): String? =
        OrgStructureMutations.promoteSubtree(doc, h)

    fun demoteSubtree(doc: OrgDocument, h: OrgHeadline): String? =
        OrgStructureMutations.demoteSubtree(doc, h)

    fun applyToEach(doc: OrgDocument, lines: Set<Int>, op: StructureOp): BulkEdit? =
        OrgStructureMutations.applyToEach(doc, lines, op)

    fun refileInsert(doc: OrgDocument, target: OrgHeadline?, subtree: String): Pair<String, Int> =
        OrgStructureMutations.refileInsert(doc, target, subtree)

    fun refileWithinFile(
        doc: OrgDocument,
        source: OrgHeadline,
        targetLine: Int?,
        prepare: (subtree: String, into: OrgDocument, target: OrgHeadline?) -> String = { s, _, _ -> s },
    ): Pair<String, Int>? = OrgStructureMutations.refileWithinFile(doc, source, targetLine, prepare)

    fun selectedRoots(doc: OrgDocument, lines: Set<Int>): List<OrgHeadline> =
        OrgStructureMutations.selectedRoots(doc, lines)

    fun liftSubtrees(doc: OrgDocument, lines: Set<Int>): LiftedSubtrees =
        OrgStructureMutations.liftSubtrees(doc, lines)

    fun insertEach(doc: OrgDocument, targetLine: Int?, subtrees: List<String>): OrgDocument? =
        OrgStructureMutations.insertEach(doc, targetLine, subtrees)

    fun refileEachWithinFile(
        doc: OrgDocument,
        lines: Set<Int>,
        targetLine: Int?,
        prepare: (index: Int, subtree: String, into: OrgDocument, target: OrgHeadline?) -> String = { _, s, _, _ -> s },
    ): OrgDocument? = OrgStructureMutations.refileEachWithinFile(doc, lines, targetLine, prepare)

    fun editEach(doc: OrgDocument, lines: Set<Int>, edit: (OrgDocument, OrgHeadline) -> String?): BulkEdit? =
        OrgStructureMutations.editEach(doc, lines, edit)

    // --- new notes ---

    fun newChild(
        doc: OrgDocument,
        h: OrgHeadline,
        title: String,
        options: NewNoteOptions = NewNoteOptions(),
    ): Pair<String, Int> = OrgNoteMutations.newChild(doc, h, title, options)

    fun newTopLevel(
        doc: OrgDocument,
        title: String,
        options: NewNoteOptions = NewNoteOptions(),
    ): Pair<String, Int> = OrgNoteMutations.newTopLevel(doc, title, options)

    fun newNoteIn(
        doc: OrgDocument,
        parent: OrgHeadline?,
        placement: NotePlacement,
        title: String,
        options: NewNoteOptions = NewNoteOptions(),
    ): Pair<String, Int> = OrgNoteMutations.newNoteIn(doc, parent, placement, title, options)

    fun insertSiblingAbove(
        doc: OrgDocument,
        h: OrgHeadline,
        title: String = "",
        options: NewNoteOptions = NewNoteOptions(),
    ): Pair<String, Int> = OrgNoteMutations.insertSiblingAbove(doc, h, title, options)

    fun insertSiblingBelow(
        doc: OrgDocument,
        h: OrgHeadline,
        title: String = "",
        options: NewNoteOptions = NewNoteOptions(),
    ): Pair<String, Int> = OrgNoteMutations.insertSiblingBelow(doc, h, title, options)

    fun pasteUnder(doc: OrgDocument, h: OrgHeadline, subtree: String): String =
        OrgNoteMutations.pasteUnder(doc, h, subtree)

}
