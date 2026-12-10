package com.rrajath.grove.notesfeature.ui.home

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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Immutable
data class NotesHomeState(
    val notes: List<NoteSummary> = emptyList(),
    val loading: Boolean = true,
    val hasMore: Boolean = false,
    val loadingMore: Boolean = false,
    /** A page query failed; wait for an explicit retry instead of looping. */
    val loadMoreFailed: Boolean = false,
)

/**
 * Keeps the Notes list across navigation so returning from a note shows the
 * cached rows immediately. The index is queried first (fast); reconcile then
 * runs in the background and publishes any external changes.
 */
class NotesHomeViewModel(
    private val engine: Engine,
    private val dispatchers: AppDispatchers,
    private val pageSize: Int = 200,
    /** Test seam for a failing page query; production always reads the engine. */
    private val queryNotes: (NoteQuery) -> List<NoteSummary> = { engine.queryNotes(it) },
) : ViewModel() {

    private val _state = MutableStateFlow(NotesHomeState())
    val state: StateFlow<NotesHomeState> = _state.asStateFlow()

    private val _refreshing = MutableStateFlow(false)
    val refreshing: StateFlow<Boolean> = _refreshing.asStateFlow()

    private var refreshJob: Job? = null
    private var loadMoreJob: Job? = null
    private var nextOffset = 0
    private var changeRefreshJob: Job? = null

    private val onEngineChanged: () -> Unit = {
        // Autosave can fire this repeatedly; coalesce into one light query.
        // This runs even while HOME is hidden, so returning from an editor
        // paints rows that already include the new or deleted note.
        changeRefreshJob?.cancel()
        changeRefreshJob = viewModelScope.launch {
            delay(500)
            refreshQuick()
        }
    }

    init {
        refresh()
        engine.addChangeListener(onEngineChanged)
    }

    /**
     * Index-only refresh for a mutation that just happened in-process. The
     * engine updates its index synchronously, so a reconcile would only add
     * cost; external changes still go through [refresh] when HOME becomes
     * visible again.
     */
    private fun refreshQuick() {
        loadMoreJob?.cancel()
        loadMoreJob = null
        if (refreshJob?.isActive == true) return
        refreshJob = viewModelScope.launch {
            val quick = withContext(dispatchers.io) {
                runCatching { query(offset = 0) }.getOrNull()
            } ?: return@launch
            publishFirstPage(quick)
        }
    }

    override fun onCleared() {
        engine.removeChangeListener(onEngineChanged)
        super.onCleared()
    }

    fun refresh() {
        // A page append from the old list must not land on the refreshed list.
        loadMoreJob?.cancel()
        loadMoreJob = null
        if (refreshJob?.isActive == true) return
        refreshJob = viewModelScope.launch {
            _refreshing.value = true
            try {
                val quick = withContext(dispatchers.io) {
                    runCatching { query(offset = 0) }.getOrNull()
                }
                if (quick != null) publishFirstPage(quick)

                val reconciled = withContext(dispatchers.io) {
                    runCatching {
                        engine.reconcile()
                        query(offset = 0)
                    }.getOrNull()
                }
                if (reconciled != null) {
                    publishFirstPage(reconciled)
                } else {
                    _state.update { it.copy(loading = false) }
                }
            } finally {
                _refreshing.value = false
            }
        }
    }

    /** Called when the list's load-more footer becomes visible. */
    fun loadMore() {
        if (refreshJob?.isActive == true || loadMoreJob?.isActive == true) return
        val current = _state.value
        if (!current.hasMore || current.loadingMore || current.loadMoreFailed) return
        loadMoreJob = viewModelScope.launch {
            _state.update { it.copy(loadingMore = true, loadMoreFailed = false) }
            val page = withContext(dispatchers.io) {
                runCatching { query(offset = nextOffset) }.getOrNull()
            }
            if (page == null) {
                _state.update { it.copy(loadingMore = false, loadMoreFailed = true) }
                return@launch
            }
            nextOffset += page.size
            _state.update { state ->
                val existing = state.notes.mapTo(HashSet()) { it.path }
                state.copy(
                    notes = state.notes + page.filterNot { it.path in existing },
                    hasMore = page.size == pageSize,
                    loadingMore = false,
                    loadMoreFailed = false,
                )
            }
        }
    }

    /** Clears a failed page attempt so the footer can try again. */
    fun retryLoadMore() {
        if (!_state.value.loadMoreFailed) return
        _state.update { it.copy(loadMoreFailed = false) }
        loadMore()
    }

    private fun publishFirstPage(page: List<NoteSummary>) {
        nextOffset = page.size
        _state.value = NotesHomeState(
            notes = page,
            loading = false,
            hasMore = page.size == pageSize,
        )
    }

    private fun query(offset: Int): List<NoteSummary> =
        queryNotes(NoteQuery(limit = pageSize, offset = offset, sort = NoteSort.UPDATED))

    companion object {
        fun factory(engine: Engine, dispatchers: AppDispatchers) =
            notesViewModelFactory { NotesHomeViewModel(engine, dispatchers) }
    }
}
