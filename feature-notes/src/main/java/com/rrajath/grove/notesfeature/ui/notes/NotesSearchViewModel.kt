package com.rrajath.grove.notesfeature.ui.notes

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.flareins.engine.Engine
import com.flareins.engine.NoteQuery
import com.flareins.engine.NoteSort
import com.flareins.engine.NoteSummary
import com.rrajath.grove.coremodel.AppDispatchers
import com.rrajath.grove.notesfeature.ui.notesViewModelFactory
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Immutable
data class NoteSearchResult(
    val path: String,
    val title: String,
    val snippet: String,
    val tags: List<String>,
)

@Immutable
data class NotesSearchState(
    val query: String = "",
    val results: List<NoteSearchResult> = emptyList(),
    val loading: Boolean = false,
    val searched: Boolean = false,
    val selectedTags: Set<String> = emptySet(),
    val tagCatalog: List<String> = emptyList(),
    val tagCounts: Map<String, Int> = emptyMap(),
    val hasMore: Boolean = false,
    /** The index could not be read; retry instead of showing "no results". */
    val failed: Boolean = false,
)

/** Tags ordered the way the filter panel should offer them: most used first. */
internal fun orderedNoteSearchTags(catalog: List<String>, counts: Map<String, Int>): List<String> =
    catalog.distinct().sortedWith(
        compareByDescending<String> { counts[it] ?: 0 }
            .thenBy { it.lowercase() },
    )

/** Upper bound on notes contributed by the full-text pass; the UI pages the merged list. */
private const val SEARCH_TEXT_NOTE_LIMIT = 5_000

/** A note matches when it carries every selected tag; multiple tags are ANDed. */
internal fun noteMatchesAllSelectedTags(noteTags: List<String>, selected: Set<String>): Boolean =
    selected.all { wanted -> noteTags.any { it.equals(wanted, ignoreCase = true) } }

/**
 * Owns note-search state for the NOTES_SEARCH back stack entry, so opening a
 * result and coming back preserves the query, selected tags and results.
 * Searches run off the UI thread; reconcile happens after the first fast query.
 */
class NotesSearchViewModel(
    private val engine: Engine,
    private val dispatchers: AppDispatchers,
    initialQuery: String = "",
    private val pageSize: Int = 60,
    /** Test seams; production reads the engine. */
    private val queryNotes: (NoteQuery) -> List<NoteSummary> = { engine.queryNotes(it) },
    private val loadAllTags: () -> List<String> = { engine.allTags() },
) : ViewModel() {

    private val _state = MutableStateFlow(NotesSearchState(query = initialQuery))
    val state: StateFlow<NotesSearchState> = _state.asStateFlow()

    private val _refreshing = MutableStateFlow(false)
    val refreshing: StateFlow<Boolean> = _refreshing.asStateFlow()

    private var searchJob: Job? = null
    private var refreshJob: Job? = null
    private var cache: SearchCache? = null
    private var initialFocusPending = true
    private var allResults: List<NoteSearchResult> = emptyList()
    /** Empty-query browse list; result rows are built a page at a time. */
    private var browseNotes: List<NoteSummary>? = null
    private var changeJob: Job? = null

    private val onEngineChanged: () -> Unit = {
        // A note saved, synced or reconciled elsewhere invalidates this cache.
        // Coalesce autosave bursts into one reload.
        changeJob?.cancel()
        changeJob = viewModelScope.launch {
            delay(1_000)
            cache = null
            scheduleSearch(debounce = false)
        }
    }

    init {
        refresh()
        engine.addChangeListener(onEngineChanged)
    }

    override fun onCleared() {
        engine.removeChangeListener(onEngineChanged)
        super.onCleared()
    }

    /** True only for the first composition of this back stack entry. */
    fun consumeInitialFocus(): Boolean {
        val pending = initialFocusPending
        initialFocusPending = false
        return pending
    }

    fun onQueryChange(value: String) {
        if (_state.value.query == value) return
        _state.update { it.copy(query = value) }
        scheduleSearch(debounce = value.isNotBlank())
    }

    fun toggleTag(tag: String) {
        _state.update {
            it.copy(
                selectedTags = if (tag in it.selectedTags) it.selectedTags - tag else it.selectedTags + tag,
            )
        }
        scheduleSearch(debounce = false)
    }

    fun clearTags() {
        if (_state.value.selectedTags.isEmpty()) return
        _state.update { it.copy(selectedTags = emptySet()) }
        scheduleSearch(debounce = false)
    }

    fun refresh() {
        // Paint the current index immediately, then bring external changes in
        // without cancelling a search the user has since typed.
        scheduleSearch(debounce = false)
        if (refreshJob?.isActive == true) return
        refreshJob = viewModelScope.launch {
            withContext(dispatchers.io) { runCatching { engine.reconcile() } }
            loadCache()?.let { cache = it }
            scheduleSearch(debounce = false)
        }
    }

    private fun scheduleSearch(debounce: Boolean) {
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            if (debounce) delay(220)
            runSearch()
        }
    }

    private suspend fun runSearch() {
        val snapshot = _state.value
        _state.update { it.copy(loading = true, failed = false) }
        val snapshotCache = cache ?: loadCache()
        if (snapshotCache == null) {
            _state.update { it.copy(loading = false, searched = true, failed = true) }
            return
        }
        cache = snapshotCache
        val loaded = withContext(dispatchers.io) {
            runCatching { search(snapshot.query, snapshot.selectedTags, snapshotCache) }.getOrNull()
        }
        if (loaded == null) {
            _state.update { it.copy(loading = false, searched = true, failed = true) }
            return
        }
        allResults = loaded.results
        browseNotes = loaded.browse
        _state.update {
            it.copy(
                results = loaded.results.take(pageSize),
                loading = false,
                searched = true,
                tagCatalog = loaded.tags,
                tagCounts = loaded.counts,
                hasMore = (loaded.browse?.size ?: loaded.results.size) > pageSize,
                failed = false,
            )
        }
    }

    /** Pull-to-refresh: reconcile, drop the cache and rerun the current search. */
    fun pullRefresh() {
        if (refreshJob?.isActive == true) return
        refreshJob = viewModelScope.launch {
            _refreshing.value = true
            try {
                withContext(dispatchers.io) { runCatching { engine.reconcile() } }
                searchJob?.cancel()
                cache = null
                runSearch()
            } finally {
                _refreshing.value = false
            }
        }
    }

    /** Retry after the index could not be read. */
    fun retry() {
        cache = null
        refresh()
    }

    /** Reveal the next page of already-computed matches. */
    fun showMore() {
        val state = _state.value
        // While a new query/tag selection is running, the footer still belongs
        // to the previous result set; don't reveal another page of it.
        if (state.loading || !state.hasMore) return
        val browse = browseNotes
        if (browse != null) {
            val next = (state.results.size + pageSize).coerceAtMost(browse.size)
            val page = browse.subList(state.results.size, next).map(::browseResult)
            _state.update {
                it.copy(
                    results = state.results + page,
                    hasMore = next < browse.size,
                )
            }
            return
        }
        val nextCount = (state.results.size + pageSize).coerceAtMost(allResults.size)
        _state.update {
            it.copy(
                results = allResults.take(nextCount),
                hasMore = nextCount < allResults.size,
            )
        }
    }

    private fun browseResult(note: NoteSummary): NoteSearchResult {
        val title = note.title?.takeIf { it.isNotBlank() }
            ?: note.path.substringAfterLast('/').removeSuffix(".md")
        val snippet = note.preview.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && it != title }
            .take(2)
            .joinToString(" ")
        return NoteSearchResult(path = note.path, title = title, snippet = snippet, tags = note.tags)
    }

    private suspend fun loadCache(): SearchCache? = withContext(dispatchers.io) {
        runCatching {
            // Engine caps one query at 500 rows; page through the whole index so
            // notes beyond the first page are still searchable and their tags
            // appear in the filter panel.
            val notes = buildList {
                var offset = 0
                while (true) {
                    val page = queryNotes(
                        NoteQuery(limit = 500, offset = offset, sort = NoteSort.UPDATED),
                    )
                    if (page.isEmpty()) break
                    addAll(page)
                    if (page.size < 500) break
                    offset += page.size
                }
            }.distinctBy { it.path }
            SearchCache(
                notes = notes,
                tags = loadAllTags(),
                counts = notes.flatMap { it.tags }.groupingBy { it }.eachCount(),
            )
        }.getOrNull()
    }

    private fun search(
        query: String,
        selectedTags: Set<String>,
        cache: SearchCache,
    ): SearchLoad {
        val text = query.trim()
        val notes = cache.notes
        val byPath = notes.associateBy { it.path }
        val allowed = notes.filter { note -> noteMatchesAllSelectedTags(note.tags, selectedTags) }
        val allowedPaths = allowed.mapTo(HashSet()) { it.path }
        val merged = LinkedHashMap<String, NoteSearchResult>()

        fun titleOf(path: String): String =
            byPath[path]?.title?.takeIf { it.isNotBlank() }
                ?: path.substringAfterLast('/').removeSuffix(".md")

        fun add(path: String, snippet: String) {
            merged[path] = NoteSearchResult(
                path = path,
                title = titleOf(path),
                snippet = snippet,
                tags = byPath[path]?.tags.orEmpty(),
            )
        }

        if (text.isEmpty()) {
            return SearchLoad(
                results = allowed.take(pageSize).map(::browseResult),
                tags = cache.tags,
                counts = cache.counts,
                browse = allowed,
            )
        } else {
            // Title/path/tag matches first, so a note named after the query is
            // not buried under body matches.
            allowed.asSequence()
                .filter { note ->
                    note.title?.contains(text, ignoreCase = true) == true ||
                        note.path.contains(text, ignoreCase = true) ||
                        note.tags.any { it.contains(text, ignoreCase = true) }
                }
                .forEach { note ->
                    add(
                        note.path,
                        note.preview
                            .lineSequence()
                            .map { it.trim() }
                            .filter { it.isNotEmpty() }
                            .take(2)
                            .joinToString(" "),
                    )
                }
            engine.searchText(text, limit = SEARCH_TEXT_NOTE_LIMIT).forEach { hit ->
                if (hit.path !in allowedPaths || hit.path in merged) return@forEach
                val note = byPath[hit.path]
                add(
                    hit.path,
                    hit.snippet
                        .ifBlank { hit.text }
                        .replace('\n', ' ')
                        .trim()
                        .take(220)
                        .ifBlank { note?.preview.orEmpty().take(220) },
                )
            }
        }

        return SearchLoad(
            results = merged.values.toList(),
            tags = cache.tags,
            counts = cache.counts,
        )
    }

    private data class SearchCache(
        val notes: List<NoteSummary>,
        val tags: List<String>,
        val counts: Map<String, Int>,
    )

    private data class SearchLoad(
        val results: List<NoteSearchResult>,
        val tags: List<String>,
        val counts: Map<String, Int>,
        /** Non-null for an empty query: rows are built page by page. */
        val browse: List<NoteSummary>? = null,
    )

    companion object {
        fun factory(engine: Engine, dispatchers: AppDispatchers, initialQuery: String = "") =
            notesViewModelFactory { NotesSearchViewModel(engine, dispatchers, initialQuery) }
    }
}
