package com.rrajath.grove.widgetfeature.widget

import androidx.annotation.StringRes
import com.rrajath.grove.agendafeature.ui.agenda.AgendaRow
import com.rrajath.grove.coremodel.search.NoteMeta
import com.rrajath.grove.coremodel.settings.GroveSettings
import com.rrajath.grove.widgetfeature.R
import java.time.LocalDate

/**
 * Which view an Agenda widget instance shows: the day-grouped agenda (the
 * default), one of the four Quick Start searches, or one saved search. Each
 * widget stores only the view's id (see [LedgerWidget]'s per-widget state).
 *
 * Pure, so the picker list and the fallback stay testable on the JVM. Quick
 * Start names come in through [QuickStartName] because they live in string
 * resources.
 */
object WidgetViews {

    /**
     * The four Quick Start searches, mirroring the Search screen's blank-state
     * cards. [id] is the reserved saved-search id a user override is stored
     * under; [labelRes] is this module's localized copy of the card's name.
     */
    enum class QuickStart(val id: String, @StringRes val labelRes: Int) {
        OVERDUE("quickstart-overdue", R.string.quick_start_overdue),
        TODAY("quickstart-today", R.string.quick_start_today),
        OPEN_TASKS("quickstart-open-tasks", R.string.quick_start_open_tasks),
        UNSCHEDULED("quickstart-unscheduled", R.string.quick_start_unscheduled),
        ;

        /** The card's query when it has no override. Mirrors the Search screen's cards. */
        fun builtInQuery(activeStates: List<String>): String = when (this) {
            OVERDUE -> if (activeStates.isEmpty()) {
                "d.overdue" // i18n: query syntax
            } else {
                activeStates.joinToString(" OR ") { kw -> "i.$kw d.overdue" }
            }
            TODAY -> "s.eq.today" // i18n: query syntax
            OPEN_TASKS -> activeStates.sorted()
                .joinToString(" OR ") { "i.${it.lowercase()}" }
                .ifEmpty { "" }
            UNSCHEDULED -> activeStates.sorted()
                .map { "s.none d.none i.${it.lowercase()}" } // i18n: query syntax
                .joinToString(" OR ")
                .ifEmpty { "s.none d.none" } // i18n: query syntax
        }
    }

    /** A Quick Start's display name, normally `context.getString(card.labelRes)`. */
    fun interface QuickStartName {
        fun of(card: QuickStart): String
    }

    /** A selectable search view: [id] is what the widget stores, [query] what it runs. */
    data class SearchView(val id: String, val name: String, val query: String)

    /**
     * One row in the view picker. [searchId] null is the agenda. [subtitle] is
     * the search expression, or the agenda's window summary.
     */
    data class PickerItem(val searchId: String?, val label: String, val subtitle: String, val selected: Boolean)

    /** Reserved Quick Start ids, hidden from the saved-search list. */
    val quickStartIds: Set<String> = QuickStart.entries.map { it.id }.toSet()

    /**
     * The saved searches the picker offers, in their saved order. Quick Start
     * override rows are left out here, the same way the Search screen's "Saved
     * Searches" list leaves them out: they're the Quick Start cards' query
     * storage, offered through [searchViews]' Quick Start entries instead.
     */
    fun selectable(saved: List<WidgetSavedSearch>): List<WidgetSavedSearch> =
        saved.filterNot { it.id in quickStartIds }

    /**
     * Every search view, in picker order: the four Quick Starts (each with its
     * override query when one exists, else its built-in; [activeStates] are the
     * vault's todo-type keywords) then the [selectable] saved searches.
     */
    fun searchViews(
        saved: List<WidgetSavedSearch>,
        activeStates: List<String>,
        names: QuickStartName,
    ): List<SearchView> =
        QuickStart.entries.map { card ->
            val override = saved.firstOrNull { it.id == card.id }?.query
            SearchView(card.id, names.of(card), override ?: card.builtInQuery(activeStates))
        } + selectable(saved).map { SearchView(it.id, it.name, it.query) }

    /**
     * The search view a widget whose stored selection is [selectedId] shows, or
     * null for the agenda: nothing stored, or the saved search was deleted.
     */
    fun resolve(
        selectedId: String?,
        saved: List<WidgetSavedSearch>,
        activeStates: List<String>,
        names: QuickStartName,
    ): SearchView? = selectedId?.let { id -> searchViews(saved, activeStates, names).firstOrNull { it.id == id } }

    /**
     * "Agenda" ([agendaLabel], subtitled [agendaSubtitle]) first, then
     * [searchViews], each subtitled with its query. Exactly one item is marked
     * selected: the resolved selection, so a dangling id marks the agenda,
     * matching what the widget itself falls back to.
     */
    fun pickerItems(
        agendaLabel: String,
        agendaSubtitle: String,
        saved: List<WidgetSavedSearch>,
        activeStates: List<String>,
        names: QuickStartName,
        selectedId: String?,
    ): List<PickerItem> {
        val views = searchViews(saved, activeStates, names)
        val current = selectedId?.takeIf { id -> views.any { it.id == id } }
        return listOf(PickerItem(null, agendaLabel, agendaSubtitle, selected = current == null)) +
            views.map { PickerItem(it.id, it.name, it.query, selected = it.id == current) }
    }

    /**
     * Search results ([headings], already in the Search screen's order) as widget
     * rows. Every row carries its date chip, since there are no day sections to
     * name the day.
     */
    fun searchRows(headings: List<NoteMeta>, today: LocalDate, settings: GroveSettings): List<AgendaRow> =
        headings.map { LedgerBuckets.widgetRow(it, today, showDate = true, settings) }
}
