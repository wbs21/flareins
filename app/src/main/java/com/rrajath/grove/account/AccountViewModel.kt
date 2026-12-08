package com.rrajath.grove.account

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.rrajath.grove.vault.FileStore
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class AccountState(
    val records: List<AccountRecord> = emptyList(),
    val loading: Boolean = true,
) {
    /** Distinct purposes, most recently used first. */
    val purposes: List<String>
        get() = records.sortedByDescending { it.date }
            .map { it.purpose }
            .distinct()
}

class AccountViewModel(private val repository: AccountRepository) : ViewModel() {

    private val _state = MutableStateFlow(AccountState())
    val state: StateFlow<AccountState> = _state.asStateFlow()

    init {
        refresh()
    }

    fun refresh() {
        viewModelScope.launch { reload() }
    }

    fun add(date: LocalDate, amountCents: Long, purpose: String) = mutate {
        repository.add(date, amountCents, purpose)
    }

    fun update(record: AccountRecord, date: LocalDate, amountCents: Long, purpose: String) = mutate {
        repository.update(record, date, amountCents, purpose)
    }

    fun delete(record: AccountRecord) = mutate {
        repository.delete(record)
    }

    private fun mutate(block: suspend () -> Unit) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { runCatching { block() } }
            reload()
        }
    }

    private suspend fun reload() {
        val records = withContext(Dispatchers.IO) {
            runCatching { repository.load() }.getOrDefault(emptyList())
        }
        _state.update { it.copy(records = records, loading = false) }
    }

    companion object {
        fun factory(store: FileStore) = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T =
                AccountViewModel(AccountRepository(store)) as T
        }
    }
}
