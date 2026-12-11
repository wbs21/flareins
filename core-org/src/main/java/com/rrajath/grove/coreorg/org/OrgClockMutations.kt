// i18n: org syntax written to .org files, never translate
package com.rrajath.grove.coreorg.org

import java.time.LocalDateTime
import java.time.ZoneId

/** Clock-in/out edits, split out of [OrgMutations]. */
internal object OrgClockMutations {

    /**
     * Clock in on [h] (`org-clock-in`): `CLOCK: [now]` at the top of its
     * `:LOGBOOK:` drawer, which is created after the planning line and any
     * `:PROPERTIES:` drawer when missing ([OrgMetadataMutations.appendLogbookEntry],
     * the same slot `org-clock-find-position` picks). With [switchTo] set and
     * [h] not already in that state, the keyword changes first
     * (`org-clock-in-switch-to-state`), with full [OrgMutations.changeKeyword]
     * semantics. A clock already running on [h] is resumed rather than doubled
     * (`org-clock-in-resume`): then only the state switch, if any, is written
     * ([OrgMutations.ClockInResult.stateOnlyChanged]), and the result is null
     * when that leaves nothing to change.
     */
    fun clockIn(doc: OrgDocument, h: OrgHeadline, now: LocalDateTime, switchTo: String? = null): OrgMutations.ClockInResult? {
        val switched = switchTo != null && h.keyword != switchTo
        val d = if (switched) {
            OrgParser.parse(OrgMutations.changeKeyword(doc, h, switchTo, doc.keywords, now, ClockOutPolicy(whenDone = false)), doc.keywords)
        } else doc
        val head = if (switched) d.headlines.first { it.lineIndex == h.lineIndex } else h
        if (d.runningClock(head) == null) {
            return OrgMutations.ClockInResult(
                OrgMetadataMutations.appendLogbookEntry(d, head, OrgClock.runningLine(now)),
                stateOnlyChanged = false,
            )
        }
        return if (switched) OrgMutations.ClockInResult(d.text, stateOnlyChanged = true) else null
    }

    /**
     * Clock out [h]'s running clock at [now] (`org-clock-out`): the open line
     * becomes `CLOCK: [start]--[now] => H:MM` in place ([OrgClock.closedLine]).
     * [start] picks one open clock when the heading has several; null takes the
     * first, as Emacs' search does. A `0:00` result with [removeZero] deletes the
     * line instead (`org-clock-out-remove-zero-time-clocks`), and the drawer with
     * it if that leaves it empty. Null when no matching clock runs on [h]. The
     * duration is wall-clock time in [zone], so a DST change is counted as Emacs counts it.
     */
    fun clockOut(
        doc: OrgDocument,
        h: OrgHeadline,
        now: LocalDateTime,
        removeZero: Boolean,
        start: LocalDateTime? = null,
        zone: ZoneId = ZoneId.systemDefault(),
    ): String? {
        val open = doc.clocks(h).firstOrNull { it.isRunning && (start == null || it.start == start) } ?: return null
        val closed = OrgClock.closedLine(doc.lines[open.lineIndex], now, zone) ?: return null
        if (removeZero && OrgClock.parse(closed, open.lineIndex)?.minutes(zone = zone) == 0) {
            return removeClockLine(doc, h, open.lineIndex)
        }
        val lines = doc.lines.toMutableList()
        lines[open.lineIndex] = closed
        return lines.joinToString("\n")
    }

    /**
     * Cancel [h]'s running clock (`org-clock-cancel`): delete the open line, and
     * the drawer around it if that leaves it empty. [start] picks the clock as in
     * [clockOut]. Null when no matching clock runs on [h].
     */
    fun cancelClock(doc: OrgDocument, h: OrgHeadline, start: LocalDateTime? = null): String? {
        val open = doc.clocks(h).firstOrNull { it.isRunning && (start == null || it.start == start) } ?: return null
        return removeClockLine(doc, h, open.lineIndex)
    }

    /**
     * Delete [h]'s clock line at [line], and its `:LOGBOOK:` drawer with it when
     * only blank lines are left between the markers, as `org-remove-empty-drawer-at`
     * does (Org counts a whitespace-only drawer as empty; golden
     * `cancel-blank-line-drawer`).
     */
    private fun removeClockLine(doc: OrgDocument, h: OrgHeadline, line: Int): String {
        val drawer = OrgMutations.headingDrawerRange(doc, h, ":LOGBOOK:")?.takeIf { line in it }
        val lines = doc.lines.toMutableList()
        val emptyAfter = drawer != null &&
            (drawer.first + 1 until drawer.last).all { it == line || doc.lines[it].isBlank() }
        if (drawer != null && emptyAfter) {
            repeat(drawer.last - drawer.first + 1) { lines.removeAt(drawer.first) }
        } else {
            lines.removeAt(line)
        }
        return lines.joinToString("\n")
    }
}
