package com.rrajath.grove.ui.search

import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import com.rrajath.grove.R
import com.rrajath.grove.coreorg.org.INTRO_LINE_INDEX
import com.rrajath.grove.coreorg.org.OrgTimestamp
import com.rrajath.grove.search.FilenameMatcher
import com.rrajath.grove.attachui.ui.attach.PreviewChip
import com.rrajath.grove.coremodel.search.Snippets
import com.rrajath.grove.coremodel.ui.util.UiText
import java.time.LocalDate
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.ImmutableSet
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentSetOf

/*
 * Search's value types: filters (tri-state facets), result/row models, and the
 * grouped UI state. Split from SearchViewModel so the screen and its tests can
 * depend on the shapes without pulling in the search pipeline.
 */

/** Sentinel bucket for notes with no TODO keyword, in both the states filter
 *  and the states catalog, distinct from any real keyword string. */
const val NO_STATE = "-"

enum class DatePreset(@StringRes val labelRes: Int) {
    ANY(R.string.date_preset_any),
    TODAY(R.string.date_preset_today),
    NEXT_7_DAYS(R.string.date_preset_next_7_days),
    OVERDUE(R.string.date_preset_overdue),
    NO_DATE(R.string.date_preset_no_date),
    CUSTOM(R.string.search_filters_custom_range),
}

/** Inclusive start/end for [DatePreset.CUSTOM]. */
@Immutable
data class DateRange(val start: LocalDate, val end: LocalDate) {
    operator fun contains(date: LocalDate): Boolean = !date.isBefore(start) && !date.isAfter(end)
}

/**
 * Each facet is tri-state: a value is included, excluded (NOT), or absent from
 * both sets: [FilterPanel]'s chips cycle a tapped value through exactly those
 * three states. Included values OR together (e.g. tag=work OR tag=urgent);
 * excluded values each independently rule a note out.
 */
@Immutable
data class SearchFilters(
    val tags: Set<String> = emptySet(),
    val excludedTags: Set<String> = emptySet(),
    val states: Set<String> = emptySet(),
    val excludedStates: Set<String> = emptySet(),
    val priorities: Set<String> = emptySet(),
    val excludedPriorities: Set<String> = emptySet(),
    val scheduled: DatePreset = DatePreset.ANY,
    val scheduledRange: DateRange? = null,
    val deadline: DatePreset = DatePreset.ANY,
    val deadlineRange: DateRange? = null,
    val active: DatePreset = DatePreset.ANY,
    val activeRange: DateRange? = null,
    val closed: DatePreset = DatePreset.ANY,
    val closedRange: DateRange? = null,
    val created: DatePreset = DatePreset.ANY,
    val createdRange: DateRange? = null,
    val notebooks: Set<String> = emptySet(),
    val excludedNotebooks: Set<String> = emptySet(),
) {
    val activeCount: Int
        get() = (if (tags.isNotEmpty() || excludedTags.isNotEmpty()) 1 else 0) +
            (if (states.isNotEmpty() || excludedStates.isNotEmpty()) 1 else 0) +
            (if (priorities.isNotEmpty() || excludedPriorities.isNotEmpty()) 1 else 0) +
            (if (scheduled != DatePreset.ANY) 1 else 0) +
            (if (deadline != DatePreset.ANY) 1 else 0) +
            (if (active != DatePreset.ANY) 1 else 0) +
            (if (closed != DatePreset.ANY) 1 else 0) +
            (if (created != DatePreset.ANY) 1 else 0) +
            (if (notebooks.isNotEmpty() || excludedNotebooks.isNotEmpty()) 1 else 0)
}

/** Adds [tag] as an included filter, clearing any exclusion of the same tag. */
internal fun SearchFilters.withTagAdded(tag: String): SearchFilters =
    copy(tags = tags + tag, excludedTags = excludedTags - tag)

/** Clears [tag] from both included and excluded filters. */
internal fun SearchFilters.withTagRemoved(tag: String): SearchFilters =
    copy(tags = tags - tag, excludedTags = excludedTags - tag)

/** A facet chip's current tri-state, for [FilterPanel]'s chip styling. */
enum class FacetState { NONE, INCLUDED, EXCLUDED }

fun <T> facetState(value: T, included: Set<T>, excluded: Set<T>): FacetState = when {
    value in included -> FacetState.INCLUDED
    value in excluded -> FacetState.EXCLUDED
    else -> FacetState.NONE
}

/** Cycles [value] through include -> exclude -> none across the given pair of sets. */
internal fun <T> cycleFacet(included: Set<T>, excluded: Set<T>, value: T): Pair<Set<T>, Set<T>> = when (value) {
    in included -> (included - value) to (excluded + value)
    in excluded -> included to (excluded - value)
    else -> (included + value) to excluded
}

@Immutable
data class SearchResult(
    val fileName: String,
    val lineIndex: Int,
    val title: String,
    val keyword: String?,
    val isDone: Boolean,
    val priority: String?,
    val scheduledLabel: String?,
    val deadlineLabel: String?,
    val deadlineOverdue: Boolean,
    /** Every bare active timestamp as a row pill label, earliest first, each with its time when set. */
    val activeLabels: ImmutableList<String> = persistentListOf(),
    val tagLine: String,
    /** Structured tags, so a row tag can be tapped to add that filter. */
    val tags: ImmutableList<String> = persistentListOf(),
    /** Raw timestamps (vs. the display-only labels above) for the swipe-to-schedule action's date picker. */
    val scheduledTs: OrgTimestamp?,
    val deadlineTs: OrgTimestamp?,
    /** Active timestamps on the heading, so the date picker's ACTIVE tab prefills. */
    val activeTs: ImmutableList<OrgTimestamp> = persistentListOf(),
)

/**
 * One row under a file group: a [Heading] the query/filters selected (the only
 * kind that gets the swipe-to-state/schedule actions), or a [Text] snippet of a
 * body line the query's words appear on.
 */
@Immutable
sealed interface SearchRow {
    val key: String

    @Immutable
    data class Heading(val result: SearchResult) : SearchRow {
        override val key: String get() = "h-${result.lineIndex}"
    }

    @Immutable
    data class Text(
        val fileName: String,
        /** The heading the line sits under, or [INTRO_LINE_INDEX] for text before the first heading. */
        val lineIndex: Int,
        /** Up to [Snippets.CONTEXT_WORDS] words either side of the match, as plain text. */
        val snippet: String,
        /** Position among the file's snippets, to keep [key] unique. */
        val ordinal: Int,
        /** Attachment links in [snippet], drawn as 1j preview chips. */
        val chips: ImmutableList<PreviewChip> = persistentListOf(),
        /** 0-based line index within the note's body (`bodyOf(h)` or `introBody`), for scroll + reveal highlight. */
        val bodyLineIndex: Int = 0,
    ) : SearchRow {
        override val key: String get() = "t-$lineIndex-$ordinal"
    }
}

@Immutable
data class SearchFileGroup(
    val fileName: String,
    val rows: ImmutableList<SearchRow>,
    /** Set when the query's text also matched this notebook's file name: the
     *  group floats above content-only groups and shows a tappable file row. */
    val nameMatch: FilenameMatch? = null,
    /** The file itself (not one of its headings) satisfied a filter-only part of
     *  the query, e.g. a `#+filetags:` tag: shows the same tappable file row. */
    val fileLevelMatch: Boolean = false,
) {
    /** The heading rows, for callers that only care about headings. */
    val headings: List<SearchResult> get() = rows.filterIsInstance<SearchRow.Heading>().map { it.result }

    /** Whether the group shows a file row above its [rows]. */
    val hasFileRow: Boolean get() = nameMatch != null || fileLevelMatch
}

/** The file-name hit behind a [SearchFileGroup.nameMatch]. */
@Immutable
data class FilenameMatch(
    /** Offsets within the base file name to emphasise in the file row. */
    val ranges: ImmutableList<IntRange>,
    /** [FilenameMatcher.Quality] ordinal; higher sorts higher. */
    val quality: Int,
)

/** One day section of the `ad.N` view (see [SearchAgenda]). */
@Immutable
data class SearchDayGroup(
    /** [SearchAgenda.OVERDUE_KEY] or the ISO date. */
    val key: String,
    val label: UiText,
    val results: ImmutableList<SearchResult>,
)

@Immutable
data class SearchCatalog(
    val tags: ImmutableList<String> = persistentListOf(),
    val states: ImmutableList<String> = persistentListOf(),
    val notebooks: ImmutableList<String> = persistentListOf(),
)

data class QuickCounts(val overdue: Int = 0, val today: Int = 0, val openTasks: Int = 0, val unscheduled: Int = 0)

data class SearchUiState(
    val query: String = "",
    val filters: SearchFilters = SearchFilters(),
    val groups: ImmutableList<SearchFileGroup> = persistentListOf(),
    /** Non-null when the query has `ad.N`: results laid out by day instead of
     *  by notebook ([groups] is then empty). */
    val days: ImmutableList<SearchDayGroup>? = null,
    val resultCount: Int = 0,
    val notebookCount: Int = 0,
    val isBlank: Boolean = true,
    val catalog: SearchCatalog = SearchCatalog(),
    val quickCounts: QuickCounts = QuickCounts(),
    /** Configured todo-type (non-done) keywords: backs the "Open tasks" quick card. */
    val activeStates: ImmutableList<String> = persistentListOf(),
    /** Current query's plain-text terms: result rows highlight these after org-rendering. */
    val matchedTerms: ImmutableList<String> = persistentListOf(),
    /** Selected search scopes; empty = full text search. Reset each visit. */
    val scopes: ImmutableSet<SearchScope> = persistentSetOf(),
)

