package com.rrajath.grove.ui.home

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.flareins.engine.Engine
import com.flareins.engine.NoteQuery
import com.flareins.engine.NoteSort
import com.flareins.engine.NoteSummary
import com.rrajath.grove.AppDispatchers
import com.rrajath.grove.ui.factory
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Immutable
data class NotesHomeState(
    val notes: List<NoteSummary> = emptyList(),
    val loading: Boolean = true,
)

/**
 * Keeps the Notes list across navigation so returning from a note shows the
 * cached rows immediately. The index is queried first (fast); reconcile then
 * runs in the background and publishes any external changes.
 */
class NotesHomeViewModel(
    private val engine: Engine,
    private val dispatchers: AppDispatchers,
) : ViewModel() {

    private val _state = MutableStateFlow(NotesHomeState())
    val state: StateFlow<NotesHomeState> = _state.asStateFlow()

    private var refreshJob: Job? = null

    init {
        refresh()
    }

    fun refresh() {
        if (refreshJob?.isActive == true) return
        refreshJob = viewModelScope.launch {
            val quick = withContext(dispatchers.io) {
                runCatching { query() }.getOrNull()
            }
            if (quick != null) {
                _state.value = NotesHomeState(notes = quick, loading = false)
            }

            val reconciled = withContext(dispatchers.io) {
                runCatching {
                    engine.reconcile()
                    query()
                }.getOrNull()
            }
            _state.value = NotesHomeState(
                notes = reconciled ?: _state.value.notes,
                loading = false,
            )
        }
    }

    private fun query(): List<NoteSummary> =
        engine.queryNotes(NoteQuery(limit = 200, sort = NoteSort.UPDATED))

    companion object {
        val Factory = factory { NotesHomeViewModel(it.notesEngine, it.dispatchers) }
    }
}
