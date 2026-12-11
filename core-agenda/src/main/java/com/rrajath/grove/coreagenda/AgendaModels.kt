package com.rrajath.grove.coreagenda

import androidx.compose.runtime.Immutable
import com.rrajath.grove.coremodel.ui.util.UiText
import com.rrajath.grove.coreorg.org.OrgTimestamp
import com.rrajath.grove.coreorg.org.PlanningKind
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf

/** Which theme color one meta chip on an agenda row renders in. */
enum class AgendaMetaTone { NORMAL, MUTED, DANGER, TAG, EVENT }

/** The optional glyph before a [AgendaMeta]'s text. */
enum class AgendaMetaIcon { NONE, CALENDAR, EVENT_DOT }

/** One entry in a row's mono meta strip: a date, deadline, event day, time range, repeater, tag, or file. */
@Immutable
data class AgendaMeta(val text: UiText, val tone: AgendaMetaTone, val icon: AgendaMetaIcon = AgendaMetaIcon.NONE) {
    /** Text that is data, not copy: a time range, tags, a file name, a repeater. */
    constructor(raw: String, tone: AgendaMetaTone, icon: AgendaMetaIcon = AgendaMetaIcon.NONE) :
        this(UiText.raw(raw), tone, icon)
}

/** One display-ready agenda row, shared by the full screen, search-agenda glue, and the widget. */
@Immutable
data class AgendaRow(
    val fileName: String,
    val lineIndex: Int,
    val title: String,
    val keyword: String?,
    val isDone: Boolean,
    val priority: String?,
    val meta: ImmutableList<AgendaMeta>,
    /** Prefills the Dates screen for the swipe-to-schedule/deadline actions. */
    val scheduledTs: OrgTimestamp?,
    val deadlineTs: OrgTimestamp?,
    /** Set when a bare active timestamp (an event) is what put this row on this day. */
    val activeTs: OrgTimestamp? = null,
    /** Every active timestamp on the heading, so the Dates screen's ACTIVE tab prefills. */
    val activeTimestamps: ImmutableList<OrgTimestamp> = persistentListOf(),
    /**
     * Set when a future repeat of this SCHEDULED or DEADLINE is what put the row
     * on this day (an Upcoming preview, see [AgendaBuckets.repeatsOn]). The row's
     * actions still run on the heading and its stored stamps.
     */
    val previewKind: PlanningKind? = null,
    /** Closed clocked minutes from the index, for the idle row's quiet logged total. */
    val clockedMinutes: Int = 0,
)

/** Why a planned row sits on a day other than its stored date. */
sealed interface RowPlacement {
    data class Repeat(val kind: PlanningKind, val ts: OrgTimestamp) : RowPlacement
    data object DueSoon : RowPlacement
}

/** A heading with no TODO keyword is an event, not a task. */
val AgendaRow.isEvent: Boolean get() = keyword == null

/** A keyword-less row's own advanceable repeater, if it has one. */
val AgendaRow.repeaterKind: PlanningKind?
    get() = when {
        keyword != null -> null
        activeTs?.repeater != null -> PlanningKind.ACTIVE
        previewKind != null -> previewKind
        scheduledTs?.repeater != null -> PlanningKind.SCHEDULED
        deadlineTs?.repeater != null -> PlanningKind.DEADLINE
        else -> null
    }

/** Whether this row gets a done affordance at all (checkbox + swipe). */
val AgendaRow.hasDoneAffordance: Boolean get() = keyword != null || repeaterKind != null
