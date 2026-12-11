// i18n: org syntax written to .org files, never translate
package com.rrajath.grove.coreorg.org

import java.time.LocalDate
import java.time.LocalDateTime

/** Keyword, planning, repeat and done transitions, split out of [OrgMutations]. */
internal object OrgPlanningMutations {

    fun setKeyword(doc: OrgDocument, h: OrgHeadline, keyword: String?): String =
        OrgMutationSupport.replaceLine(doc, h.lineIndex, OrgMutationSupport.headlineLine(h.level, keyword, h.priority, h.title, h.tags))


    fun setPriority(doc: OrgDocument, h: OrgHeadline, priority: Char?): String =
        OrgMutationSupport.replaceLine(doc, h.lineIndex, OrgMutationSupport.headlineLine(h.level, h.keyword, priority, h.title, h.tags))


    fun setTags(doc: OrgDocument, h: OrgHeadline, tags: List<String>): String =
        OrgMutationSupport.replaceLine(doc, h.lineIndex, OrgMutationSupport.headlineLine(h.level, h.keyword, h.priority, h.title, tags))


    fun setScheduled(doc: OrgDocument, h: OrgHeadline, ts: OrgTimestamp?): String =
        OrgMutationSupport.writePlanning(doc, h, h.planning.copy(scheduled = ts))


    fun setDeadline(doc: OrgDocument, h: OrgHeadline, ts: OrgTimestamp?): String =
        OrgMutationSupport.writePlanning(doc, h, h.planning.copy(deadline = ts))


    /**
     * Write SCHEDULED and DEADLINE in one edit: what the Dates screen's "Apply
     * both dates" commits. Doing it as a single [writePlanning] keeps the two
     * timestamps on one planning line and makes the pair a single undo step,
     * which chaining [setScheduled] into [setDeadline] would not.
     */
    fun setPlanningDates(
        doc: OrgDocument,
        h: OrgHeadline,
        scheduled: OrgTimestamp?,
        deadline: OrgTimestamp?,
    ): String = OrgMutationSupport.writePlanning(doc, h, h.planning.copy(scheduled = scheduled, deadline = deadline))


    /**
     * Write [h]'s bare active timestamps as one dedicated line right after any
     * planning line, above its drawers, unless [h] has a `:PROPERTIES:` drawer:
     * then the line goes below the drawer run ([keepPropertiesVisible]), since
     * Org ignores a property drawer that doesn't directly follow the headline
     * or planning line. If a "pure active-timestamp line" (only `<…>` stamps +
     * whitespace) is already in either slot it is replaced and moved to the
     * right one; otherwise one is inserted. An empty [stamps] removes the
     * dedicated line. Active timestamps typed inline in prose are left
     * untouched — only this one managed line is edited, mirroring [writePlanning].
     */
    fun setActiveTimestamps(doc: OrgDocument, h: OrgHeadline, stamps: List<OrgTimestamp>): String {
        val lines = doc.lines.toMutableList()
        val limit = minOf(h.contentEnd, lines.size)
        val newSlot = OrgMutationSupport.planningAdjacentStart(doc, h)
        var newSlotCount = 0
        while (newSlot + newSlotCount < limit && OrgMutationSupport.isPureActiveTimestampLine(lines[newSlot + newSlotCount])) {
            newSlotCount++
        }
        // Below-drawer position: one or more consecutive pure timestamp lines at
        // the start of the body — only when the canonical slot doesn't have any.
        val oldSlot = h.bodyStart
        var oldSlotCount = 0
        if (newSlotCount == 0) {
            while (oldSlot + oldSlotCount < limit && OrgMutationSupport.isPureActiveTimestampLine(lines[oldSlot + oldSlotCount])) {
                oldSlotCount++
            }
        }
        val indent = when {
            newSlotCount > 0 -> OrgMutationSupport.leadingWhitespace(lines[newSlot])
            oldSlotCount > 0 -> OrgMutationSupport.leadingWhitespace(lines[oldSlot])
            else -> OrgMutationSupport.metadataIndent(doc, h)
        }
        val newLine = stamps
            .filter { it.active }
            .takeIf { it.isNotEmpty() }
            ?.joinToString(" ", prefix = indent) { it.format() }
        // oldSlot sits after newSlot, so removing it first doesn't shift newSlot's index.
        if (oldSlotCount > 0) lines.subList(oldSlot, oldSlot + oldSlotCount).clear()
        if (newSlotCount > 0) lines.subList(newSlot, newSlot + newSlotCount).clear()
        if (newLine != null) lines.add(newSlot, newLine)
        OrgMutationSupport.keepPropertiesVisible(lines, h.lineIndex, h.contentEnd + lines.size - doc.lines.size)
        return lines.joinToString("\n")
    }


    /**
     * SCHEDULED / DEADLINE and the dedicated active-timestamp line in one logical
     * edit: what the Dates editor's "Apply" commits. The planning line is written
     * first, then the document is re-parsed so [setActiveTimestamps] places its
     * line after the (possibly just-added) planning line — the same re-parse
     * dance [markDone] does.
     */
    fun setPlanningAndActiveTimestamps(
        doc: OrgDocument,
        h: OrgHeadline,
        scheduled: OrgTimestamp?,
        deadline: OrgTimestamp?,
        active: List<OrgTimestamp>,
    ): String {
        val withPlanning = setPlanningDates(doc, h, scheduled, deadline)
        val redoc = OrgParser.parse(withPlanning, doc.keywords)
        val again = redoc.headlines.first { it.lineIndex == h.lineIndex }
        return setActiveTimestamps(redoc, again, active)
    }


    /**
     * Complete on a repeating bare active timestamp: the stamp dated [date] gets
     * [OrgTimestamp.advanceRepeater] applied to it and every other stamp is left
     * untouched. A stamp on the dedicated line (the managed line
     * [setActiveTimestamps] rewrites) is advanced through that writer; one typed
     * inline in the body is advanced in place, the rest of its line kept
     * byte-for-byte. There is no keyword to preserve or transition here (a bare
     * timestamp reminder is keyword-less by definition), so unlike [markDone]
     * this never touches the heading line or logs a state change. Returns null
     * when no repeating stamp is dated [date] -- nothing to advance.
     */
    fun advanceActiveTimestamp(
        doc: OrgDocument,
        h: OrgHeadline,
        date: LocalDate,
        now: LocalDateTime,
    ): String? {
        val stamps = h.dedicatedActiveTimestamps
        val idx = stamps.indexOfFirst { it.date == date && it.repeats }
        if (idx != -1) {
            val advanced = stamps.toMutableList()
            advanced[idx] = advanced[idx].advanceRepeater(now)
            return setActiveTimestamps(doc, h, advanced)
        }
        // Inline in the body: drawers and planning sit above bodyStart, so a
        // SCHEDULED/DEADLINE sharing [date] is never picked up by mistake.
        val lines = doc.lines.toMutableList()
        for (i in h.bodyStart until minOf(h.contentEnd, lines.size)) {
            val shifted = OrgTimestamp.shiftRepeaterOn(lines[i], date, now) ?: continue
            lines[i] = shifted
            return lines.joinToString("\n")
        }
        return null
    }


    /**
     * Whether marking [h] done repeats it instead of closing it, decided the way
     * Emacs's org-get-repeat does: any active timestamp in the entry (title,
     * SCHEDULED/DEADLINE, the dedicated line, body, drawers) carries a non-zero
     * repeater. A repeater only on a body timestamp counts as much as one on
     * SCHEDULED.
     */
    fun isRepeating(doc: OrgDocument, h: OrgHeadline): Boolean =
        entryLineRange(doc, h).any { i ->
            OrgTimestamp.parseAll(doc.lines[i]).any { it.active && it.repeats }
        }


    /**
     * Complete on a repeating SCHEDULED/DEADLINE for a keyword-less heading: only
     * [kind]'s timestamp gets [OrgTimestamp.advanceRepeater] applied to it, the
     * other planning field (if any) is left untouched. Mirrors
     * [advanceActiveTimestamp]'s cleanliness -- no keyword, LOGBOOK entry, or
     * LAST_REPEAT property is touched, unlike [markDone]'s repeating branch,
     * which does all of that for an actual TODO-keyword task. Returns null when
     * [kind]'s timestamp is absent or has no repeater -- nothing to advance.
     */
    fun advanceRepeatingPlanning(
        doc: OrgDocument,
        h: OrgHeadline,
        kind: PlanningKind,
        now: LocalDateTime,
    ): String? {
        val ts = when (kind) {
            PlanningKind.SCHEDULED -> h.planning.scheduled
            PlanningKind.DEADLINE -> h.planning.deadline
            PlanningKind.ACTIVE -> null
        }?.takeIf { it.repeater != null } ?: return null
        return OrgMutationSupport.writePlanning(
            doc, h,
            when (kind) {
                PlanningKind.SCHEDULED -> h.planning.copy(scheduled = ts.advanceRepeater(now))
                PlanningKind.DEADLINE -> h.planning.copy(deadline = ts.advanceRepeater(now))
                PlanningKind.ACTIVE -> return null
            },
        )
    }


    /**
     * Mark done per org rules (Emacs's org-auto-repeat-maybe). A repeating entry
     * ([isRepeating]: a repeater on any active timestamp in it, body ones
     * included) is not closed: every repeating active timestamp shifts to its
     * next date, a SCHEDULED without a repeater and any CLOSED stamp are
     * dropped, the keyword returns to [repeatToState], and the transition is
     * logged plus stamped as LAST_REPEAT. Otherwise the keyword becomes
     * [doneKeyword] and a CLOSED stamp is added. Leaving a todo-type keyword (or
     * none) also logs a `- State` entry at the top of the LOGBOOK drawer; a
     * done-to-done change (DONE to CANCELLED) never repeats and only refreshes
     * CLOSED. A clock running on [h] is first closed at [now] when [clock] says
     * so (`org-clock-out-when-done`), on the repeating path too, as Emacs' hook
     * still sees the DONE state there.
     */
    fun markDone(
        doc: OrgDocument,
        h: OrgHeadline,
        doneKeyword: String,
        now: LocalDateTime,
        clock: ClockOutPolicy = ClockOutPolicy(),
    ): String {
        // Close the clock first, then mark done on the result. Closing never
        // moves the heading line, so it is re-found by that line.
        val closed = if (clock.whenDone) OrgClockMutations.clockOut(doc, h, now, clock.removeZero) else null
        if (closed == null) return markDoneUnclocked(doc, h, doneKeyword, now)
        val redoc = OrgParser.parse(closed, doc.keywords)
        return markDoneUnclocked(redoc, redoc.headlines.first { it.lineIndex == h.lineIndex }, doneKeyword, now)
    }


    /**
     * Inverse of [markDone] for the non-repeating case: restore [activeKeyword]
     * and drop the CLOSED stamp, the way `org-todo` back to TODO does. A
     * repeating heading never reaches a done keyword in the first place, so
     * there is nothing to invert there.
     */
    fun reopen(doc: OrgDocument, h: OrgHeadline, activeKeyword: String?): String {
        val cleared = OrgMutationSupport.writePlanning(doc, h, h.planning.copy(closed = null))
        val redoc = OrgParser.parse(cleared, doc.keywords)
        val again = redoc.headlines.first { it.lineIndex == h.lineIndex }
        return setKeyword(redoc, again, activeKeyword)
    }


    /**
     * Single entry point for every "change this heading's TODO state" UI action
     * (metadata sheet chips, Outline/Search swipe state pickers): picking a
     * done-type [newKeyword] applies full "mark done" semantics, and leaving a
     * done-type keyword (including clearing it to no keyword at all) always
     * drops the stale CLOSED stamp via [reopen], the way `org-todo` does. A
     * plain keyword-to-keyword change with neither end done-type is a bare
     * [setKeyword].
     */
    fun changeKeyword(
        doc: OrgDocument,
        h: OrgHeadline,
        newKeyword: String?,
        keywords: OrgKeywords,
        now: LocalDateTime,
        clock: ClockOutPolicy = ClockOutPolicy(),
    ): String = when {
        newKeyword != null && keywords.isDone(newKeyword) -> markDone(doc, h, newKeyword, now, clock)
        h.keyword != null && keywords.isDone(h.keyword) -> reopen(doc, h, newKeyword)
        else -> setKeyword(doc, h, newKeyword)
    }

    /** The heading line through the last line before the next heading. */
    private fun entryLineRange(doc: OrgDocument, h: OrgHeadline): IntRange =
        h.lineIndex until minOf(h.contentEnd, doc.lines.size)

    /**
     * The keyword a repeating entry returns to after being marked done, per
     * Emacs's org-auto-repeat-maybe: the heading's own `REPEAT_TO_STATE`
     * property when it names a configured keyword, else the first active
     * keyword of the sequence (so `NEXT` goes back to `TODO`). A heading with no
     * keyword stays without one.
     */
    private fun repeatToState(doc: OrgDocument, h: OrgHeadline): String? {
        h.properties["REPEAT_TO_STATE"]?.trim()?.takeIf { it in doc.keywords.all }?.let { return it }
        if (h.keyword == null) return null
        return doc.keywords.active.firstOrNull() ?: h.keyword
    }

    /** [markDone] past its clock-out step. */
    private fun markDoneUnclocked(doc: OrgDocument, h: OrgHeadline, doneKeyword: String, now: LocalDateTime): String {
        val today = now.toLocalDate()
        val wasDone = h.keyword != null && doc.keywords.isDone(h.keyword)
        return if (!wasDone && isRepeating(doc, h)) {
            val stamp = OrgTimestamp(today, time = now.toLocalTime().withSecond(0).withNano(0), active = false)
            fun reparse(text: String): Pair<OrgDocument, OrgHeadline> {
                val d = OrgParser.parse(text, doc.keywords)
                return d to d.headlines.first { it.lineIndex == h.lineIndex }
            }
            // The planning line sits below the heading, so dropping it never
            // moves h.lineIndex: every step re-finds the heading by that line.
            val planning = h.planning.copy(closed = null, scheduled = h.planning.scheduled?.takeIf { it.repeats })
            val (doc1, h1) = reparse(if (planning != h.planning) OrgMutationSupport.writePlanning(doc, h, planning) else doc.text)
            val lines = doc1.lines.toMutableList()
            for (i in entryLineRange(doc1, h1)) lines[i] = OrgTimestamp.shiftRepeaters(lines[i], now)
            val (doc2, h2) = reparse(lines.joinToString("\n"))
            val toState = repeatToState(doc, h)
            val (doc3, h3) = if (toState != h2.keyword) reparse(setKeyword(doc2, h2, toState)) else doc2 to h2
            // Recorded as a transition to [doneKeyword] even though the keyword
            // reverts, same as Emacs logging the DONE note on a repeat.
            val (doc4, h4) = reparse(OrgMetadataMutations.appendLogbookEntry(doc3, h3, OrgMutationSupport.logStateChangeLine(doneKeyword, h.keyword ?: "", stamp)))
            OrgMetadataMutations.upsertProperty(doc4, h4, "LAST_REPEAT", stamp.format())
        } else {
            val stamp = OrgTimestamp(today, time = now.toLocalTime().withSecond(0).withNano(0), active = false)
            val withClosed = OrgMutationSupport.writePlanning(doc, h, h.planning.copy(closed = stamp))
            val redoc = OrgParser.parse(withClosed, doc.keywords)
            val again = redoc.headlines.first { it.lineIndex == h.lineIndex }
            val withKeyword = setKeyword(redoc, again, doneKeyword)
            if (wasDone) return withKeyword
            val doc2 = OrgParser.parse(withKeyword, doc.keywords)
            val h2 = doc2.headlines.first { it.lineIndex == h.lineIndex }
            OrgMetadataMutations.appendLogbookEntry(doc2, h2, OrgMutationSupport.logStateChangeLine(doneKeyword, h.keyword ?: "", stamp))
        }
    }

}
