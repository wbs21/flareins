package com.rrajath.grove.checkinfeature.checkin

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.rrajath.grove.coreorg.vault.FileStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.flareins.record.CheckinProject

data class CheckinsState(
    val projects: List<CheckinProject> = emptyList(),
    val loading: Boolean = true,
    val showArchived: Boolean = false,
)

class CheckinsViewModel(private val repository: CheckinRepository) : ViewModel() {

    private val _state = MutableStateFlow(CheckinsState())
    val state: StateFlow<CheckinsState> = _state.asStateFlow()

    fun refresh() {
        viewModelScope.launch { reload() }
    }

    fun toggleArchived() {
        _state.update { it.copy(showArchived = !it.showArchived) }
    }

    fun create(title: String, description: String) = mutate {
        repository.create(title, description)
    }

    fun update(project: CheckinProject, title: String, description: String) = mutate {
        repository.update(project.fileName, title, description)
    }

    fun setArchived(project: CheckinProject, archived: Boolean) = mutate {
        repository.setArchived(project.fileName, archived)
    }

    fun move(project: CheckinProject, delta: Int) = mutate {
        repository.move(project.fileName, delta)
    }

    fun delete(project: CheckinProject) = mutate {
        repository.delete(project.fileName)
    }

    private fun mutate(block: suspend () -> Unit) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { runCatching { block() } }
            reload()
        }
    }

    private suspend fun reload() {
        val projects = withContext(Dispatchers.IO) {
            runCatching { repository.list() }.getOrDefault(emptyList())
        }
        _state.update { it.copy(projects = projects, loading = false) }
    }

    companion object {
        fun factory(store: FileStore) = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T =
                CheckinsViewModel(CheckinRepository(store)) as T
        }
    }
}
