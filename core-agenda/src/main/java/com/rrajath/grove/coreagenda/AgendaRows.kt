package com.rrajath.grove.coreagenda

import com.rrajath.grove.coremodel.search.NoteMeta
import com.rrajath.grove.coremodel.settings.GroveSettings
import com.rrajath.grove.coremodel.ui.util.UiText
import com.rrajath.grove.coreorg.org.OrgTimestamp
import com.rrajath.grove.coreorg.org.PlanningKind
import kotlinx.collections.immutable.toImmutableList
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/** Builds the display row shared by the Agenda screen and the ledger widget. */
object AgendaRows {

    private val CLOCK: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH)

        /**
         * Builds one agenda row from a matched [NoteMeta]. Pure (no instance
         * state), so it lives here for direct unit testing.
         *
         * When [activeTs] is set the row is an *event* placed on that bare
         * active timestamp: it renders its own time range and repeater, and
         * never the overdue / `⚑` deadline styling. It also gets a violet `●`
         * day chip *unless* [eventDay] is set — a non-null [eventDay] means the
         * caller is rendering the row under a day section whose header already
         * names the day, so the chip would just repeat it. `p.agendaShowTimestamps`
         * overrides that suppression, and separately adds the SCHEDULED date chip
         * on non-event rows even when the day is already implied — both stay
         * alongside the DEADLINE indicators, which always show regardless.
         * [scheduledTs]/[deadlineTs] on the row still carry the heading's real
         * planning so swipe-to-schedule prefills correctly.
         */
        /** A deadline chip: the `⚑` flag before [text]. */
        private fun flagged(text: UiText): UiText = UiText.res(R.string.agenda_meta_flagged, text)

        fun row(
            m: NoteMeta,
            today: LocalDate,
            showDate: Boolean,
            p: GroveSettings,
            activeTs: OrgTimestamp? = null,
            eventDay: LocalDate? = null,
            placement: RowPlacement? = null,
        ): AgendaRow {
            val scheduledTs = m.scheduled?.let { OrgTimestamp.parse(it) }
            val deadlineTs = m.deadline?.let { OrgTimestamp.parse(it) }
            val allActive = m.active
                ?.let { OrgTimestamp.parseAll(it).filter { ts -> ts.active } }
                .orEmpty()
                .toImmutableList()

            if (activeTs != null) {
                val meta = buildList {
                    // Omitted under a day section (eventDay set): the section
                    // header already names the day. agendaShowTimestamps
                    // overrides that suppression, per-row.
                    if (eventDay == null || p.agendaShowTimestamps) {
                        add(
                            AgendaMeta(
                                // eventDay is the day this occurrence is shown under, which for a
                                // ranged timestamp differs from activeTs.date (the range's start).
                                AgendaBuckets.dayLabel(eventDay ?: activeTs.date, today),
                                AgendaMetaTone.EVENT,
                                icon = AgendaMetaIcon.EVENT_DOT,
                            ),
                        )
                    }
                    activeTs.time?.let { start ->
                        val range = start.format(CLOCK) + (activeTs.endTime?.let { "–${it.format(CLOCK)}" } ?: "")
                        add(AgendaMeta(range, AgendaMetaTone.NORMAL))
                    }
                    activeTs.repeater?.let { add(AgendaMeta("↻ $it", AgendaMetaTone.MUTED)) }
                    if (p.agendaShowTags) {
                        m.inheritedTags.takeIf { it.isNotEmpty() }
                            ?.let { add(AgendaMeta(it.joinToString(":", ":", ":"), AgendaMetaTone.TAG)) }
                    }
                    if (p.agendaShowFile) add(AgendaMeta(m.fileName, AgendaMetaTone.MUTED))
                }
                return AgendaRow(
                    fileName = m.fileName,
                    lineIndex = m.lineIndex,
                    title = m.title,
                    keyword = m.keyword,
                    isDone = m.isDoneKeyword,
                    priority = m.priority,
                    meta = meta.toImmutableList(),
                    scheduledTs = scheduledTs,
                    deadlineTs = deadlineTs,
                    activeTs = activeTs,
                    activeTimestamps = allActive,
                    clockedMinutes = m.clockedMinutes,
                )
            }

            fun MutableList<AgendaMeta>.addTimeRange(ts: OrgTimestamp) {
                ts.time?.let { start ->
                    add(AgendaMeta(start.format(CLOCK) + (ts.endTime?.let { "–${it.format(CLOCK)}" } ?: ""), AgendaMetaTone.NORMAL))
                }
            }

            fun MutableList<AgendaMeta>.addTagsAndFile() {
                if (p.agendaShowTags) {
                    m.inheritedTags.takeIf { it.isNotEmpty() }
                        ?.let { add(AgendaMeta(it.joinToString(":", ":", ":"), AgendaMetaTone.TAG)) }
                }
                if (p.agendaShowFile) add(AgendaMeta(m.fileName, AgendaMetaTone.MUTED))
            }

            if (placement != null) {
                val meta = buildList {
                    when (placement) {
                        // A future repeat under its day section: the same chips a
                        // planned row gets on that day, from the projected stamp.
                        is RowPlacement.Repeat -> {
                            val isDeadline = placement.kind == PlanningKind.DEADLINE
                            if (showDate || p.agendaShowTimestamps) {
                                val label = AgendaBuckets.dayLabel(placement.ts.date, today)
                                add(
                                    if (isDeadline) AgendaMeta(flagged(label), AgendaMetaTone.DANGER)
                                    else AgendaMeta(label, AgendaMetaTone.NORMAL, icon = AgendaMetaIcon.CALENDAR),
                                )
                            } else if (isDeadline) {
                                add(AgendaMeta(flagged(UiText.res(R.string.agenda_meta_due)), AgendaMetaTone.DANGER))
                            }
                            addTimeRange(placement.ts)
                            placement.ts.repeater?.let { add(AgendaMeta("↻ $it", AgendaMetaTone.MUTED)) }
                        }
                        // A deadline inside its prewarning window: when it falls and how far off.
                        RowPlacement.DueSoon -> {
                            val dl = deadlineTs ?: return@buildList
                            val left = ChronoUnit.DAYS.between(today, dl.date)
                            val inDays = UiText.plural(R.plurals.agenda_meta_in_days, left.toInt())
                            val text = UiText.res(R.string.agenda_meta_due_soon, dl.date.format(AgendaBuckets.SHORT_DATE), inDays)
                            add(AgendaMeta(flagged(text), AgendaMetaTone.DANGER))
                            addTimeRange(dl)
                            dl.repeater?.let { add(AgendaMeta("↻ $it", AgendaMetaTone.MUTED)) }
                        }
                    }
                    addTagsAndFile()
                }
                return AgendaRow(
                    fileName = m.fileName,
                    lineIndex = m.lineIndex,
                    title = m.title,
                    keyword = m.keyword,
                    isDone = m.isDoneKeyword,
                    priority = m.priority,
                    meta = meta.toImmutableList(),
                    scheduledTs = scheduledTs,
                    deadlineTs = deadlineTs,
                    activeTimestamps = allActive,
                    previewKind = (placement as? RowPlacement.Repeat)?.kind,
                    clockedMinutes = m.clockedMinutes,
                )
            }

            // Issue #116: a missed DEADLINE is overdue (red "late"), whatever the
            // SCHEDULED date; a past SCHEDULED with no missed deadline is carried
            // onto today with a calm "Nd ago" chip, since it only marks when the
            // work was meant to start.
            val deadlineMissed = deadlineTs != null && deadlineTs.date.isBefore(today)
            val carried = !deadlineMissed && scheduledTs != null && scheduledTs.date.isBefore(today)
            // The timestamp that decides which day the row lands on.
            val anchor = if (deadlineMissed) deadlineTs else scheduledTs ?: deadlineTs
            val anchorDate = anchor?.date
            // Deadline-only: the row's own date *is* the deadline, so it reads red.
            val deadlineOnly = deadlineTs != null && scheduledTs == null

            val meta = buildList {
                when {
                    deadlineMissed -> {
                        val dl = deadlineTs!!
                        val lateText = UiText.plural(R.plurals.agenda_meta_days_late, ChronoUnit.DAYS.between(dl.date, today).toInt())
                        add(AgendaMeta(flagged(UiText.res(R.string.agenda_meta_late, dl.date.format(AgendaBuckets.SHORT_DATE), lateText)), AgendaMetaTone.DANGER))
                        // The plan rides along, quietly: it no longer decides where the row goes.
                        scheduledTs?.let {
                            add(AgendaMeta(UiText.raw(it.date.format(AgendaBuckets.SHORT_DATE)), AgendaMetaTone.MUTED, icon = AgendaMetaIcon.CALENDAR))
                        }
                    }
                    carried -> {
                        // Always shown, even under Today's own section: how long ago
                        // the work was meant to start is the row's whole point.
                        val ago = UiText.plural(R.plurals.agenda_meta_days_ago, ChronoUnit.DAYS.between(scheduledTs!!.date, today).toInt())
                        add(AgendaMeta(ago, AgendaMetaTone.NORMAL, icon = AgendaMetaIcon.CALENDAR))
                    }
                    // agendaShowTimestamps adds the SCHEDULED date chip even under
                    // Date grouping (where the day section already names the day) —
                    // but never for a deadline-only row, whose "⚑ due" already covers it.
                    (showDate || (p.agendaShowTimestamps && scheduledTs != null)) && anchorDate != null -> {
                        val dateText = AgendaBuckets.dayLabel(anchorDate, today)
                        add(
                            if (deadlineOnly) AgendaMeta(flagged(dateText), AgendaMetaTone.DANGER)
                            else AgendaMeta(dateText, AgendaMetaTone.NORMAL, icon = AgendaMetaIcon.CALENDAR),
                        )
                    }
                    deadlineOnly -> add(AgendaMeta(flagged(UiText.res(R.string.agenda_meta_due)), AgendaMetaTone.DANGER))
                }
                anchor?.time?.let { start ->
                    val range = start.format(CLOCK) + (anchor.endTime?.let { "–${it.format(CLOCK)}" } ?: "")
                    add(AgendaMeta(range, AgendaMetaTone.NORMAL))
                }
                if (carried && deadlineTs != null) {
                    // How close the real promise is: "⚑ due" today, else "⚑ Nov 26 · in 3d".
                    val left = ChronoUnit.DAYS.between(today, deadlineTs.date)
                    val text = if (left == 0L) {
                        UiText.res(R.string.agenda_meta_due)
                    } else {
                        UiText.res(
                            R.string.agenda_meta_due_soon,
                            deadlineTs.date.format(AgendaBuckets.SHORT_DATE),
                            UiText.plural(R.plurals.agenda_meta_in_days, left.toInt()),
                        )
                    }
                    add(AgendaMeta(flagged(text), AgendaMetaTone.DANGER))
                } else if (!deadlineMissed && deadlineTs != null && scheduledTs != null) {
                    add(AgendaMeta("⚑ ${deadlineTs.date.format(AgendaBuckets.SHORT_DATE)}", AgendaMetaTone.DANGER))
                }
                (scheduledTs?.repeater ?: deadlineTs?.repeater)?.let {
                    add(AgendaMeta("↻ $it", AgendaMetaTone.MUTED))
                }
                if (p.agendaShowTags) {
                    // Own tags + ancestor tags, per org-mode tag inheritance (see
                    // OrgDocument.inheritedTags): a sub-heading's row must show its
                    // parents' tags too, not just its own.
                    m.inheritedTags.takeIf { it.isNotEmpty() }
                        ?.let { add(AgendaMeta(it.joinToString(":", ":", ":"), AgendaMetaTone.TAG)) }
                }
                if (p.agendaShowFile) add(AgendaMeta(m.fileName, AgendaMetaTone.MUTED))
            }

            return AgendaRow(
                fileName = m.fileName,
                lineIndex = m.lineIndex,
                title = m.title,
                keyword = m.keyword,
                isDone = m.isDoneKeyword,
                priority = m.priority,
                meta = meta.toImmutableList(),
                scheduledTs = scheduledTs,
                deadlineTs = deadlineTs,
                activeTimestamps = allActive,
                clockedMinutes = m.clockedMinutes,
            )
        }
}
