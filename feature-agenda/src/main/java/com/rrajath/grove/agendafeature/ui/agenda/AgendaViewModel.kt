package com.rrajath.grove.agendafeature.ui.agenda

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.rrajath.grove.coremodel.AppDispatchers
import com.rrajath.grove.agendafeature.R
import com.rrajath.grove.attachlib.attach.AttachmentFollow
import com.rrajath.grove.attachlib.attach.FileRewrite
import com.rrajath.grove.attachlib.attach.FollowAction
import com.rrajath.grove.attachlib.attach.rewritesFor
import com.rrajath.grove.coreorg.clock.ClockFix
import com.rrajath.grove.coreorg.clock.ClockId
import com.rrajath.grove.coreorg.clock.ClockResult
import com.rrajath.grove.coreorg.org.LocalDates
import com.rrajath.grove.coreorg.org.OrgDocument
import com.rrajath.grove.coreorg.org.OrgHeadline
import com.rrajath.grove.coreorg.org.OrgKeywords
import com.rrajath.grove.coreorg.org.OrgMutations
import com.rrajath.grove.coreorg.org.OrgParser
import com.rrajath.grove.coreorg.org.OrgTimestamp
import com.rrajath.grove.coreorg.org.PlanningKind
import com.rrajath.grove.coreorg.org.nextRepeatOccurrence
import com.rrajath.grove.coreorg.org.uiDateLocale
import com.rrajath.grove.coremodel.search.NoteKey
import com.rrajath.grove.coremodel.search.NoteMeta
import com.rrajath.grove.coremodel.settings.AgendaGrouping
import com.rrajath.grove.coremodel.settings.AgendaStateFilter
import com.rrajath.grove.coremodel.settings.AgendaSwipeAction
import com.rrajath.grove.coremodel.settings.GroveSettings
import com.rrajath.grove.coremodel.sync.SyncTrigger
import com.rrajath.grove.agendafeature.host.AgendaClock
import com.rrajath.grove.taskeditor.R as TaskEditorR
import com.rrajath.grove.agendafeature.host.AgendaSettings
import com.rrajath.grove.coreagenda.AgendaBuckets
import com.rrajath.grove.coreagenda.AgendaIndex
import com.rrajath.grove.coreagenda.AgendaMeta
import com.rrajath.grove.coreagenda.AgendaMetaIcon
import com.rrajath.grove.coreagenda.AgendaMetaTone
import com.rrajath.grove.coreagenda.AgendaRow
import com.rrajath.grove.coreagenda.AgendaRows.row
import com.rrajath.grove.coreagenda.RowPlacement
import com.rrajath.grove.coreagenda.hasDoneAffordance
import com.rrajath.grove.coreagenda.repeaterKind
import com.rrajath.grove.taskeditor.ui.clock.ClockAction
import com.rrajath.grove.taskeditor.ui.clock.ClockActions
import com.rrajath.grove.coremodel.ui.util.UiText
import com.rrajath.grove.taskeditor.ui.util.markedDoneMessage
import com.rrajath.grove.coreui.ui.vault.OutlineSnack
import com.rrajath.grove.taskeditor.ui.vault.relocateHeadline
import com.rrajath.grove.coreorg.vault.restoreUnchanged
import com.rrajath.grove.coreorg.vault.UndoFile
import com.rrajath.grove.taskeditor.vault.AutoArchive
import com.rrajath.grove.taskeditor.vault.StateChangeResult
import com.rrajath.grove.coreorg.vault.Vault
import kotlin.math.abs
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.ImmutableMap
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.collections.immutable.toImmutableMap
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.util.Locale


/** One "Group by" bucket: a stable [key] (list keys), the [label] shown uppercased, its count, and its rows. */
@Immutable
data class AgendaGroup(val key: String, val label: UiText, val count: Int, val rows: ImmutableList<AgendaRow>)

/** The Today/Upcoming segmented control. Navigational, so it is not persisted. */
enum class AgendaTab { TODAY, UPCOMING }

/** The FlareIns Tasks tab's state filter; independent of the date-based agenda. */
enum class TaskStatusTab { TODO, DOING, DONE, ALL }

@Immutable
data class StatusTask(val meta: NoteMeta, val status: TaskStatusTab)

data class TaskStatusState(
    val tab: TaskStatusTab = TaskStatusTab.TODO,
    val counts: Map<TaskStatusTab, Int> = emptyMap(),
    val rows: ImmutableList<StatusTask> = persistentListOf(),
    val loading: Boolean = true,
)

data class AgendaUiState(
    /** "Wednesday": the big header line. */
    val headerDay: String = "",
    /** "July 29": the mono sub-line, followed by [todayCount]. */
    val headerDate: String = "",
    val todayCount: Int = 0,
    val tab: AgendaTab = AgendaTab.TODAY,
    val leversOpen: Boolean = false,
    val overdueOpen: Boolean = false,
    val overdue: ImmutableList<AgendaRow> = persistentListOf(),
    val groups: ImmutableList<AgendaGroup> = persistentListOf(),
    val grouping: AgendaGrouping = AgendaGrouping.DATE,
    val stateFilter: AgendaStateFilter = AgendaStateFilter.Open,
    /** The vault's active (todo-type) keywords: one "Show" chip each, between Open and Everything. */
    val activeKeywords: ImmutableList<String> = persistentListOf(),
    val showTags: Boolean = true,
    val showFile: Boolean = false,
    val showTimestamps: Boolean = false,
    val swipeLeftAction: AgendaSwipeAction = AgendaSwipeAction.MARK_DONE,
    val swipeRightAction: AgendaSwipeAction = AgendaSwipeAction.SET_SCHEDULED,
) {
    val overdueCount: Int get() = overdue.size
    val isEmpty: Boolean get() = overdue.isEmpty() && groups.isEmpty()
}

/**
 * Projection of [GroveSettings] onto just the fields [AgendaViewModel] reads, so
 * an unrelated preference write does not trigger a full agenda recompute. All
 * `equals`/`hashCode` via `data class`; used only as a `distinctUntilChangedBy` key.
 */
/** One emission of the agenda's inputs: settings, keywords, planned rows, and the undated inbox. */
private data class AgendaInputs(
    val settings: GroveSettings,
    val keywords: OrgKeywords,
    val planned: List<NoteMeta>,
    val undated: List<NoteMeta>,
    val tasks: List<NoteMeta>,
)

private data class AgendaPrefs(
    val groupingToday: AgendaGrouping,
    val groupingUpcoming: AgendaGrouping,
    val stateFilterToday: AgendaStateFilter,
    val stateFilterUpcoming: AgendaStateFilter,
    val showTags: Boolean,
    val showFile: Boolean,
    val showTimestamps: Boolean,
    val swipeLeft: AgendaSwipeAction,
    val swipeRight: AgendaSwipeAction,
    val deadlineWarningDays: Int,
    val uiDateLocale: com.rrajath.grove.coremodel.settings.DateLocalePreference,
) {
    constructor(s: GroveSettings) : this(
        s.agendaGroupingToday,
        s.agendaGroupingUpcoming,
        s.agendaStateFilterToday,
        s.agendaStateFilterUpcoming,
        s.agendaShowTags,
        s.agendaShowFile,
        s.agendaShowTimestamps,
        s.agendaSwipeLeftAction,
        s.agendaSwipeRightAction,
        s.agendaDeadlineWarningDays,
        s.uiDateLocale,
    )
}

/**
 * The "Agenda A · focus" screen from `design/Grove.dc.html`: today's work first,
 * an overdue card above it, and a levers panel that re-buckets the same list by
 * date, priority, tag, or file.
 *
 * An item belongs to exactly one day (its SCHEDULED date if it has one, else
 * its DEADLINE), which is what makes the "Group by · Date" buckets disjoint. A
 * heading that has both shows on its scheduled day with a red `⚑ <date>` chip
 * announcing the deadline, rather than appearing twice.
 *
 * Unlike Search, Agenda also owns a mutation path: the row checkbox toggles
 * done, swipe gestures (configured in Settings § Agenda) set SCHEDULED/DEADLINE
 * or mark done, and the overdue card's "Move to today" rewrites every overdue
 * planning date at once. All of them are undoable while the snackbar is up.
 */
class AgendaViewModel(
    private val settings: AgendaSettings,
    private val keywordsFlow: StateFlow<OrgKeywords>,
    private val index: AgendaIndex,
    private val vaultFlow: StateFlow<Vault?>,
    private val sync: SyncTrigger,
    private val dispatchers: AppDispatchers,
    private val clock: AgendaClock,
    private val attachFollow: AttachmentFollow = AttachmentFollow.None,
) : ViewModel() {

    private val _state = MutableStateFlow(AgendaUiState())
    val state: StateFlow<AgendaUiState> = _state

    private val _taskStatus = MutableStateFlow(TaskStatusState())
    val taskStatus: StateFlow<TaskStatusState> = _taskStatus

    /** Each open clock's start, by index key: the running row's ticking badge. */
    val clockStarts: StateFlow<ImmutableMap<NoteKey, LocalDateTime>> = clock.running
        .map { clocks -> clocks.associate { NoteKey(it.fileName, it.lineIndex) to it.start }.toImmutableMap() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), persistentMapOf())

    /** The switch and resolve dialogs a row's clock-in waits on; shown by `ClockDialogsHost`. */
    val clockActions = ClockActions()

    /** Undo snackbar for the mutating actions (design spec: ~4.2s with an UNDO action). */
    private val _snack = MutableStateFlow<OutlineSnack?>(null)
    val snack: StateFlow<OutlineSnack?> = _snack

    private var matched: List<NoteMeta> = emptyList()
    /** Open tasks with no plan; Agenda shows them in the "No date" section (Today only). */
    private var undated: List<NoteMeta> = emptyList()
    /** Every keyworded heading, for the Tasks tab's state lists. */
    private var allTasks: List<NoteMeta> = emptyList()
    private var statusTab = TaskStatusTab.TODO
    private var windowDays = INITIAL_WINDOW_DAYS

    @Volatile
    private var prefs: GroveSettings = GroveSettings()

    @Volatile
    private var keywords: OrgKeywords = OrgKeywords.DEFAULT

    // Session-only view state; the levers themselves persist via settings.
    private var tab = AgendaTab.TODAY
    private var leversOpen = false
    private var overdueOpen = false

    @Volatile
    private var loadingMore = false

    private var eventId = 0L

    /** Every file one action touched, before and after: "Move to today" spans several. */
    private var undoSnapshot: List<UndoFile> = emptyList()

    init {
        // Combined into one collector so a settings write, a keywords change,
        // and a Room `plannedNotes` emission arriving close together each
        // update this ViewModel's fields and call buildState() exactly once,
        // in order — not as three independently launched recompute()
        // coroutines racing to write `_state.value` last (PERFORMANCE_AUDIT
        // 2026-09-16 F2). Gated on the handful of settings fields the agenda
        // actually reads: without that, any DataStore write re-buckets the
        // whole agenda — expanding a folder in Notebooks, pinning a notebook,
        // a colour change, a dismissed NEW badge. Mirrors `TreeInputs` in
        // VaultViewModels. Only rows with a SCHEDULED, a DEADLINE, or a bare
        // active timestamp: the agenda places notes purely by those dates, so
        // a note with none of them can never surface here and there is no
        // reason to hold one in memory.
        viewModelScope.launch(dispatchers.default) {
            combine(
                settings.settings.distinctUntilChangedBy { AgendaPrefs(it) },
                keywordsFlow,
                index.plannedNotes(),
                index.undatedTasks(),
                index.allTasks(),
            ) { settings, kw, notes, undatedNotes, taskNotes ->
                AgendaInputs(settings, kw, notes, undatedNotes, taskNotes)
            }
                .collect { inputs ->
                    prefs = inputs.settings
                    keywords = inputs.keywords
                    matched = inputs.planned
                    undated = inputs.undated
                    allTasks = inputs.tasks
                    _state.value = buildState()
                    _taskStatus.value = buildTaskStatus()
                }
        }
    }

    // --- view state ---

    fun setTab(next: AgendaTab) {
        tab = next
        recompute()
    }

    fun setTaskStatusTab(next: TaskStatusTab) {
        statusTab = next
        _taskStatus.value = buildTaskStatus()
    }

    fun toggleLevers() {
        leversOpen = !leversOpen
        recompute()
    }

    fun toggleOverdue() {
        overdueOpen = !overdueOpen
        recompute()
    }

    /** Writes whichever tab is currently showing, so Today and Upcoming keep independent choices. */
    fun setGrouping(grouping: AgendaGrouping) = persist {
        if (tab == AgendaTab.TODAY) it.setAgendaGroupingToday(grouping) else it.setAgendaGroupingUpcoming(grouping)
    }

    fun setStateFilter(filter: AgendaStateFilter) = persist {
        if (tab == AgendaTab.TODAY) it.setAgendaStateFilterToday(filter) else it.setAgendaStateFilterUpcoming(filter)
    }

    fun setShowTags(show: Boolean) = persist { it.setAgendaShowTags(show) }

    fun setShowFile(show: Boolean) = persist { it.setAgendaShowFile(show) }

    fun setShowTimestamps(show: Boolean) = persist { it.setAgendaShowTimestamps(show) }

    private fun persist(block: suspend (AgendaSettings) -> Unit) {
        viewModelScope.launch { block(settings) }
    }

    /** Grows the future-day window on scroll; overdue and today never repage. */
    fun loadMoreDays() {
        if (loadingMore || windowDays >= MAX_WINDOW_DAYS) return
        loadingMore = true
        windowDays = (windowDays + PAGE_SIZE).coerceAtMost(MAX_WINDOW_DAYS)
        viewModelScope.launch(dispatchers.default) {
            _state.value = buildState()
            loadingMore = false
        }
    }

    private fun recompute() {
        viewModelScope.launch(dispatchers.default) { _state.value = buildState() }
    }

    // --- list construction ---

    private fun buildTaskStatus(): TaskStatusState {
        val firstActive = keywords.active.firstOrNull()
        val classified = allTasks.mapNotNull { meta ->
            val keyword = meta.keyword ?: return@mapNotNull null
            val status = when {
                meta.isDoneKeyword || keywords.isDone(keyword) -> TaskStatusTab.DONE
                keyword == firstActive -> TaskStatusTab.TODO
                else -> TaskStatusTab.DOING
            }
            StatusTask(meta, status)
        }
        val counts = TaskStatusTab.entries.associateWith { status ->
            if (status == TaskStatusTab.ALL) classified.size
            else classified.count { it.status == status }
        }
        val visible = classified.filter { statusTab == TaskStatusTab.ALL || it.status == statusTab }
        val sorted = visible.sortedWith(
            compareBy<StatusTask> { task -> task.status.ordinal }
                .thenBy { task -> task.meta.scheduledDate ?: LocalDate.MAX }
                .thenBy { task -> task.meta.deadlineDate ?: LocalDate.MAX }
                .thenBy { task -> priorityRank(task.meta.priority) }
                .thenByDescending { task -> task.meta.lastModified }
                .thenBy { task -> task.meta.title.lowercase() },
        )
        return TaskStatusState(
            tab = statusTab,
            counts = counts,
            rows = sorted.toImmutableList(),
            loading = false,
        )
    }

    private fun priorityRank(priority: String?): Int = when (priority?.uppercase()) {
        "A" -> 0
        "B" -> 1
        "C" -> 2
        null, "" -> 3
        else -> 4
    }

    private fun buildState(): AgendaUiState {
        val today = LocalDate.now()
        val p = prefs
        val active = keywords.active
        val isTodayTab = tab == AgendaTab.TODAY
        // Each tab keeps its own grouping and state filter (Settings § Agenda
        // levers), so changing one on Today never re-buckets or re-filters
        // Upcoming, and vice versa.
        val grouping = if (isTodayTab) p.agendaGroupingToday else p.agendaGroupingUpcoming
        val rawFilter = if (isTodayTab) p.agendaStateFilterToday else p.agendaStateFilterUpcoming
        // A persisted keyword filter can outlive the keyword itself (the user
        // edited todoKeywords); fall back rather than showing an empty list
        // with no chip selected.
        val filter = rawFilter
            .takeUnless { it is AgendaStateFilter.Keyword && it.name !in active }
            ?: AgendaStateFilter.Open
        val visible = matched.filter { AgendaBuckets.keep(it, filter) }
        val visibleUndated = undated.filter { AgendaBuckets.keep(it, filter) }
        // A SCHEDULED delay cookie keeps the plan off the agenda for now; the
        // heading's events and deadline prewarning still count.
        val plannable = visible.filterNot { AgendaBuckets.delayed(it, today) }

        val todayItems = AgendaBuckets.plannedToday(plannable, today)
        // Past SCHEDULED, deadline not missed: rolls onto today after today's own rows.
        val carriedItems = AgendaBuckets.carriedOver(plannable, today)
        val overdueItems = AgendaBuckets.overdue(plannable, today)
        val futureItems = AgendaBuckets.upcoming(plannable, today, windowDays)
        // Events (bare active timestamps) dated today, for the Today tab and the count.
        val todayEvents = AgendaBuckets.activeEventsOn(visible, today)
        // Deadlines coming up, minus headings already on today's list or in
        // the overdue card: one row per heading per day.
        val onTodayKeys = (todayItems + carriedItems + overdueItems + todayEvents.map { it.first })
            .map { it.fileName to it.lineIndex }.toSet()
        val dueSoonItems = AgendaBuckets.dueSoon(visible, today, p.agendaDeadlineWarningDays)
            .filter { (it.fileName to it.lineIndex) !in onTodayKeys }

        val list = if (isTodayTab) todayItems + carriedItems else futureItems
        // Date grouping already puts the day in the section header; every other
        // grouping mixes days together, so the rows have to carry it themselves.
        val showDate = grouping != AgendaGrouping.DATE && !isTodayTab

        // Events only weave into the Date grouping (both tabs); Priority/Tag/File
        // are deliberate slices and stay planned-rows-only.
        val dueSoonGroup = if (isTodayTab && dueSoonItems.isNotEmpty()) {
            listOf(
                AgendaGroup(
                    DUE_SOON_KEY,
                    UiText.res(R.string.agenda_section_due_soon),
                    dueSoonItems.size,
                    dueSoonItems.map { row(it, today, showDate = false, p = p, placement = RowPlacement.DueSoon) }
                        .toImmutableList(),
                ),
            )
        } else {
            emptyList()
        }
        val groups = dueSoonGroup + if (grouping == AgendaGrouping.DATE) {
            dateGroups(visible, plannable, if (isTodayTab) todayItems else list, carriedItems, today, isTodayTab, windowDays, p)
        } else {
            AgendaBuckets.group(list, today, grouping, isTodayTab)
                .map { b ->
                    AgendaGroup(b.key, b.label, b.notes.size, b.notes.map { row(it, today, showDate, p) }.toImmutableList())
                }
        } + if (isTodayTab && visibleUndated.isNotEmpty()) {
            listOf(
                AgendaGroup(
                    UNDATED_KEY,
                    UiText.res(R.string.agenda_section_undated),
                    visibleUndated.size,
                    visibleUndated.map { row(it, today, showDate = false, p = p) }.toImmutableList(),
                ),
            )
        } else {
            emptyList()
        }

        return AgendaUiState(
            headerDay = today.dayOfWeek.getDisplayName(TextStyle.FULL, uiDateLocale()),
            headerDate = today.format(HEADER_DATE),
            todayCount = todayItems.size + carriedItems.size + todayEvents.size,
            tab = tab,
            leversOpen = leversOpen,
            overdueOpen = overdueOpen,
            overdue = overdueItems.map { row(it, today, showDate = true, p = p) }.toImmutableList(),
            groups = groups.toImmutableList(),
            grouping = grouping,
            stateFilter = filter,
            activeKeywords = active.toImmutableList(),
            showTags = p.agendaShowTags,
            showFile = p.agendaShowFile,
            showTimestamps = p.agendaShowTimestamps,
            swipeLeftAction = p.agendaSwipeLeftAction,
            swipeRightAction = p.agendaSwipeRightAction,
        )
    }

    /** One row's worth of "something on this day": a planned heading or a bare-timestamp event. */
    private sealed interface DayEntry {
        val meta: NoteMeta

        data class Planned(override val meta: NoteMeta) : DayEntry
        data class Event(override val meta: NoteMeta, val ts: OrgTimestamp) : DayEntry
        data class Repeat(override val meta: NoteMeta, val kind: PlanningKind, val ts: OrgTimestamp) : DayEntry

        /** Untimed entries sort last within a day, matching [AgendaBuckets.BY_TIME]. */
        fun sortTime(): LocalTime = when (this) {
            is Planned -> (if (meta.scheduledDate != null) meta.scheduledTime else meta.deadlineTime) ?: LocalTime.MAX
            is Event -> ts.time ?: LocalTime.MAX
            is Repeat -> ts.time ?: LocalTime.MAX
        }
    }

    /**
     * The "Group by · Date" buckets with bare-timestamp events woven in. Planned
     * headings keep their one-day-each rule; each event contributes one row per
     * day it covers, sorted into that day's bucket by time. A heading that is
     * both scheduled/deadlined and carries an active date lands twice only when
     * those dates differ — on the same day it is one plan, not a plan plus an
     * event, so the active-timestamp occurrence for that day is dropped.
     *
     * Upcoming also previews each later repeat of a repeating SCHEDULED or
     * DEADLINE ([AgendaBuckets.repeatsOn]) from [plannable], the headings whose
     * plan isn't held back by a delay cookie. A preview takes the heading's one
     * row for that day, so an event of the same heading on that day is dropped.
     *
     * On Today, [carried] (past SCHEDULED, see [AgendaBuckets.carriedOver])
     * gets its own "Carried over" section below the day's own time-sorted rows,
     * already oldest first; a carried heading also suppresses its own event
     * occurrence today.
     */
    private fun dateGroups(
        visible: List<NoteMeta>,
        plannable: List<NoteMeta>,
        planned: List<NoteMeta>,
        carried: List<NoteMeta>,
        today: LocalDate,
        isTodayTab: Boolean,
        windowDays: Int,
        p: GroveSettings,
    ): List<AgendaGroup> {
        fun bucket(
            key: String,
            label: UiText,
            day: LocalDate,
            entries: List<DayEntry>,
            trailing: List<NoteMeta> = emptyList(),
        ): AgendaGroup {
            val sorted = entries.sortedWith(
                compareBy<DayEntry> { it.sortTime() }.thenBy { it.meta.title.lowercase() },
            ) + trailing.map { DayEntry.Planned(it) }
            val rows = sorted.map { e ->
                when (e) {
                    is DayEntry.Planned -> row(e.meta, today, showDate = false, p = p)
                    is DayEntry.Event -> row(e.meta, today, showDate = false, p = p, activeTs = e.ts, eventDay = day)
                    is DayEntry.Repeat ->
                        row(e.meta, today, showDate = false, p = p, placement = RowPlacement.Repeat(e.kind, e.ts))
                }
            }
            return AgendaGroup(key, label, rows.size, rows.toImmutableList())
        }

        /** Drops event occurrences whose heading is already planned for this same day. */
        fun eventsNotAlreadyPlanned(
            events: List<Pair<NoteMeta, OrgTimestamp>>,
            dayPlanned: List<NoteMeta>,
        ): List<Pair<NoteMeta, OrgTimestamp>> {
            val plannedKeys = dayPlanned.map { it.fileName to it.lineIndex }.toSet()
            return events.filter { (m, _) -> (m.fileName to m.lineIndex) !in plannedKeys }
        }

        if (isTodayTab) {
            val events = eventsNotAlreadyPlanned(AgendaBuckets.activeEventsOn(visible, today), planned + carried)
            val entries = planned.map { DayEntry.Planned(it) } + events.map { DayEntry.Event(it.first, it.second) }
            val todaySection = if (entries.isEmpty()) emptyList() else listOf(
                bucket(
                    AgendaBuckets.SCHEDULED_TODAY_KEY,
                    UiText.res(R.string.agenda_section_scheduled_today),
                    today,
                    entries,
                ),
            )
            // Past SCHEDULED, still open, deadline not missed: its own section below the day's rows.
            val carriedSection = if (carried.isEmpty()) emptyList() else listOf(
                bucket(CARRIED_OVER_KEY, UiText.res(R.string.agenda_section_carried_over), today, emptyList(), trailing = carried),
            )
            return todaySection + carriedSection
        }

        val horizon = today.plusDays((windowDays - 1).coerceAtLeast(0).toLong())
        val plannedByDay = planned.groupBy { AgendaBuckets.whenDate(it)!! }
        val days = generateSequence(today.plusDays(1)) { it.plusDays(1) }.takeWhile { !it.isAfter(horizon) }.toList()
        val repeatsByDay = days
            .associateWith { day -> AgendaBuckets.repeatsOn(plannable, day, today) }
            .filterValues { it.isNotEmpty() }
        val eventsByDay = days
            .associateWith { day ->
                eventsNotAlreadyPlanned(
                    AgendaBuckets.activeEventsOn(visible, day),
                    plannedByDay[day].orEmpty() + repeatsByDay[day].orEmpty().map { it.meta },
                )
            }
            .filterValues { it.isNotEmpty() }
        return (plannedByDay.keys + repeatsByDay.keys + eventsByDay.keys).toSortedSet().map { day ->
            val entries = plannedByDay[day].orEmpty().map { DayEntry.Planned(it) } +
                repeatsByDay[day].orEmpty().map { DayEntry.Repeat(it.meta, it.kind, it.ts) } +
                eventsByDay[day].orEmpty().map { DayEntry.Event(it.first, it.second) }
            bucket(day.toString(), AgendaBuckets.dayLabel(day, today), day, entries)
        }
    }

    // --- swipe-to-act mutations ---

    fun setScheduled(fileName: String, lineIndex: Int, title: String, ts: OrgTimestamp?) =
        mutatePlanning(fileName, lineIndex, title) { doc, h -> OrgMutations.setScheduled(doc, h, ts) }

    fun setDeadline(fileName: String, lineIndex: Int, title: String, ts: OrgTimestamp?) =
        mutatePlanning(fileName, lineIndex, title) { doc, h -> OrgMutations.setDeadline(doc, h, ts) }

    /** Planning dates + the dedicated active line in one edit: what the Dates screen commits. */
    fun setPlanningDates(
        fileName: String,
        lineIndex: Int,
        title: String,
        scheduled: OrgTimestamp?,
        deadline: OrgTimestamp?,
        active: List<OrgTimestamp>,
    ) = mutatePlanning(fileName, lineIndex, title) { doc, h ->
        OrgMutations.setPlanningAndActiveTimestamps(doc, h, scheduled, deadline, active)
    }

    /**
     * The heading the row at [lineIndex] titled [title] stands for in [doc], read
     * under the write lock. Rows come from the index, which can lag the file
     * (a sync since the last index pass): when the row's heading can't be
     * found for sure, nothing is written, a snackbar says so, and the file is
     * reindexed so the list catches up.
     */
    private fun rowHeadline(fileName: String, doc: OrgDocument, lineIndex: Int, title: String): OrgHeadline? =
        doc.relocateHeadline(lineIndex, title) ?: run {
            sync.requestReindex(fileName, doc.text, "agenda row out of date")
            showSnack(UiText.res(R.string.row_changed_not_applied), undoable = false)
            null
        }

    private fun mutatePlanning(fileName: String, lineIndex: Int, title: String, block: (OrgDocument, OrgHeadline) -> String) {
        viewModelScope.launch {
            val vault = vaultFlow.value ?: return@launch
            vault.withWriteLock {
                val doc = withContext(dispatchers.io) { vault.open(fileName) } ?: return@launch
                val headline = rowHeadline(fileName, doc, lineIndex, title) ?: return@launch
                val newText = withContext(dispatchers.default) { block(doc, headline) }
                withContext(dispatchers.io) { vault.save(fileName, newText) }
                sync.requestReindex(fileName, newText, "agenda planning edit")
            }
        }
    }

    /**
     * Swipe-to-done: sets the heading to the first configured done-type keyword
     * (never hardcoded "DONE", so a custom `todoKeywords` config is respected),
     * via org "mark done" semantics (`OrgMutations.markDone`: repeater advance
     * if the planning date repeats, else a CLOSED stamp).
     */
    fun markDone(fileName: String, lineIndex: Int, title: String) = toggleDone(fileName, lineIndex, title)

    /**
     * State-list "Doing" action: the second configured active keyword
     * (`IN-PROGRESS` by default), or the first when the vault defines only one.
     */
    fun markDoing(fileName: String, lineIndex: Int, title: String) {
        viewModelScope.launch {
            val vault = vaultFlow.value ?: return@launch
            vault.withWriteLock {
                val doc = withContext(dispatchers.io) { vault.open(fileName) } ?: return@launch
                val headline = rowHeadline(fileName, doc, lineIndex, title) ?: return@launch
                val doingKeyword = doc.keywords.active.getOrNull(1)
                    ?: doc.keywords.active.firstOrNull()
                    ?: return@launch
                if (headline.keyword == doingKeyword) return@launch
                val newText = withContext(dispatchers.default) {
                    OrgMutations.changeKeyword(
                        doc,
                        headline,
                        doingKeyword,
                        doc.keywords,
                        LocalDateTime.now(),
                    )
                }
                undoSnapshot = listOf(UndoFile(fileName, doc.text, newText))
                withContext(dispatchers.io) { vault.save(fileName, newText) }
                sync.requestReindex(fileName, newText, "task doing")
                showSnack(UiText.res(R.string.tasks_snack_doing))
            }
        }
    }

    /**
     * The row checkbox. Marks an open heading done, and reopens a done one,
     * reachable whenever the "Everything" filter is showing completed rows.
     */
    fun toggleDone(fileName: String, lineIndex: Int, title: String) {
        viewModelScope.launch {
            val vault = vaultFlow.value ?: return@launch
            vault.withWriteLock {
                val doc = withContext(dispatchers.io) { vault.open(fileName) } ?: return@launch
                val headline = rowHeadline(fileName, doc, lineIndex, title) ?: return@launch
                // A keyword-less heading is a bare-timestamp event: nothing to complete,
                // and marking it done would fabricate a DONE keyword it never had.
                if (headline.keyword == null) return@launch
                if (headline.keyword in doc.keywords.done) {
                    val newText = withContext(dispatchers.default) {
                        OrgMutations.reopen(doc, headline, doc.keywords.active.firstOrNull())
                    }
                    undoSnapshot = listOf(UndoFile(fileName, doc.text, newText))
                    withContext(dispatchers.io) { vault.save(fileName, newText) }
                    sync.requestReindex(fileName, newText, "agenda toggle done")
                    showSnack(UiText.res(R.string.agenda_snack_reopened))
                    return@launch
                }
                val doneKeyword = doc.keywords.done.firstOrNull() ?: return@launch
                val currentSettings = settings.settings.first()
                when (
                    val result = AutoArchive.apply(vault, currentSettings, doc, fileName, headline, doneKeyword, LocalDateTime.now())
                ) {
                    is StateChangeResult.Plain -> {
                        undoSnapshot = listOf(UndoFile(fileName, doc.text, result.text))
                        withContext(dispatchers.io) { vault.save(fileName, result.text) }
                        sync.requestReindex(fileName, result.text, "agenda toggle done")
                        val next = result.doc.headlines.firstOrNull { it.lineIndex == headline.lineIndex }
                            ?.let { nextRepeatOccurrence(headline, it) }
                        showSnack(markedDoneMessage(next, LocalDate.now()))
                    }
                    is StateChangeResult.Archived -> {
                        undoSnapshot = if (result.sourceFile == result.destFile) {
                            listOf(UndoFile(result.sourceFile, doc.text, result.sourceText))
                        } else {
                            listOf(
                                UndoFile(fileName, doc.text, result.sourceText),
                                UndoFile(result.destFile, result.destTextBefore, result.destText),
                            )
                        }
                        withContext(dispatchers.io) { vault.save(fileName, result.sourceText) }
                        sync.requestReindex(fileName, result.sourceText, "agenda toggle done")
                        if (result.destFile != fileName) {
                            withContext(dispatchers.io) { vault.save(result.destFile, result.destText) }
                            sync.requestReindex(result.destFile, result.destText, "agenda toggle done")
                            attachFollow.filesRewritten(
                                listOf(
                                    FileRewrite(fileName, doc.text, result.sourceText),
                                    FileRewrite(result.destFile, result.destTextBefore, result.destText),
                                ),
                                FollowAction.Archived,
                            )
                        }
                        showSnack(UiText.res(TaskEditorR.string.snack_marked_done_refiled, result.label))
                    }
                }
            }
        }
    }

    /**
     * The done affordance on a keyword-less row with a repeater ([AgendaRow.repeaterKind]
     * non-null): advances only that row's own timestamp to its next occurrence, the
     * same clean mutation the notification's Complete action uses for this case --
     * no keyword, LOGBOOK, or LAST_REPEAT is touched, and [AutoArchive] never runs
     * since there's no keyword to archive on.
     */
    fun advanceRepeater(row: AgendaRow) {
        viewModelScope.launch {
            val vault = vaultFlow.value ?: return@launch
            vault.withWriteLock {
                val doc = withContext(dispatchers.io) { vault.open(row.fileName) } ?: return@launch
                val headline = rowHeadline(row.fileName, doc, row.lineIndex, row.title) ?: return@launch
                val kind = row.repeaterKind
                val newText = withContext(dispatchers.default) {
                    when (kind) {
                        PlanningKind.SCHEDULED, PlanningKind.DEADLINE ->
                            OrgMutations.advanceRepeatingPlanning(doc, headline, kind, LocalDateTime.now())
                        PlanningKind.ACTIVE ->
                            row.activeTs?.date?.let { OrgMutations.advanceActiveTimestamp(doc, headline, it, LocalDateTime.now()) }
                        null -> null
                    }
                } ?: return@launch
                undoSnapshot = listOf(UndoFile(row.fileName, doc.text, newText))
                withContext(dispatchers.io) { vault.save(row.fileName, newText) }
                sync.requestReindex(row.fileName, newText, "agenda advance repeater")
                val next = OrgParser.parse(newText, doc.keywords).headlines
                    .firstOrNull { it.lineIndex == headline.lineIndex }
                    ?.let { nextRepeatOccurrence(headline, it) }
                showSnack(markedDoneMessage(next, LocalDate.now()))
            }
        }
    }

    /**
     * Swipe panel's "Clock" action, the agenda's `I` / `O`: clock out the row's
     * heading when its clock runs, else clock in on it, closing whatever runs
     * elsewhere once the switch or resolve dialog ([clockActions]) is answered:
     * [fixes] and [switchConfirmed] carry those answers. [title] names the row there.
     */
    fun toggleClock(
        fileName: String,
        lineIndex: Int,
        title: String = "",
        fixes: Map<ClockId, ClockFix> = emptyMap(),
        switchConfirmed: Boolean = false,
    ) {
        viewModelScope.launch {
            // Not running.value: on a cold start that is still the empty seed.
            val open = clock.openClocks().firstOrNull { it.fileName == fileName && it.lineIndex == lineIndex }
            val result = if (open != null) {
                clock.clockOut(open)
            } else {
                clock.clockIn(fileName, lineIndex, fixes = fixes, switchConfirmed = switchConfirmed)
            }
            if (clockActions.offer(result, title) { f, confirmed -> toggleClock(fileName, lineIndex, title, f, confirmed) }) return@launch
            if (result is ClockResult.Done) {
                undoSnapshot = ClockActions.undoFiles(result)
            }
            val minutes = if (open != null) {
                (result as? ClockResult.Done)?.writes
                    ?.firstOrNull { it.fileName == fileName }
                    ?.let { ClockActions.loggedMinutes(it.doc, open.start) }
            } else {
                null
            }
            // A NotFound row went stale; the next index pass redraws the agenda.
            ClockActions.message(if (open != null) ClockAction.OUT else ClockAction.IN, result, minutes)
                ?.let { showSnack(it, undoable = result is ClockResult.Done) }
        }
    }

    /** Swipe panel's "Note" action: org's C-c C-z, logged into the LOGBOOK drawer. */
    fun addNote(fileName: String, lineIndex: Int, title: String, note: String) {
        if (note.isBlank()) return
        viewModelScope.launch {
            val vault = vaultFlow.value ?: return@launch
            vault.withWriteLock {
                val doc = withContext(dispatchers.io) { vault.open(fileName) } ?: return@launch
                val headline = rowHeadline(fileName, doc, lineIndex, title) ?: return@launch
                val newText = withContext(dispatchers.default) {
                    val now = LocalDateTime.now()
                    val stamp = OrgTimestamp(
                        now.toLocalDate(),
                        time = now.toLocalTime().withSecond(0).withNano(0),
                        active = false,
                    )
                    OrgMutations.appendLogbookNote(doc, headline, note.trim(), stamp)
                }
                withContext(dispatchers.io) { vault.save(fileName, newText) }
                sync.requestReindex(fileName, newText, "agenda note added")
                showSnack(UiText.res(R.string.agenda_snack_note_added), undoable = false)
            }
        }
    }

    fun undo() {
        val snaps = undoSnapshot
        if (snaps.isEmpty()) return
        undoSnapshot = emptyList()
        _snack.value = null
        viewModelScope.launch {
            val vault = vaultFlow.value ?: return@launch
            vault.withWriteLock {
                val rewrites = withContext(dispatchers.io) { vault.rewritesFor(snaps.map { it.fileName to it.before }) }
                // Refused when a file changed since the action: restoring would drop that change.
                if (!withContext(dispatchers.io) { vault.restoreUnchanged(snaps) }) {
                    return@launch showSnack(UiText.res(TaskEditorR.string.undo_file_changed), undoable = false)
                }
                snaps.forEach { sync.requestReindex(it.fileName, it.before, "agenda undo") }
                attachFollow.filesRewritten(rewrites, FollowAction.Undone)
            }
        }
    }

    private fun showSnack(message: UiText, undoable: Boolean = true) {
        val s = OutlineSnack(message, ++eventId, undoable)
        _snack.value = s
        viewModelScope.launch {
            delay(4200)
            if (_snack.value?.id == s.id) _snack.value = null
        }
    }

    companion object {
        /** Today's prewarned-deadline section, shown above the day's own rows. */
        const val DUE_SOON_KEY = "due-soon"

        /** Today's past-SCHEDULED, still-open headings, shown below the day's own rows (Date grouping only). */
        const val CARRIED_OVER_KEY = "carried-over"

        /** Open tasks with no plan, shown last on Today (FlareIns' one-step inbox). */
        const val UNDATED_KEY = "undated"

        private const val INITIAL_WINDOW_DAYS = 14
        private const val PAGE_SIZE = 14

        // Safety cap: stops loadMoreDays() from growing forever if the user
        // scrolls through a long stretch with nothing scheduled.
        private const val MAX_WINDOW_DAYS = 366

        private val HEADER_DATE: DateTimeFormatter get() = LocalDates.formatter("MMMMd", "MMMM d")

    }
}
