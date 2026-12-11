package com.rrajath.grove.accountfeature.account

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.rrajath.grove.coreorg.vault.FileStore
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.flareins.record.AccountRecord

data class AccountState(
    val records: List<AccountRecord> = emptyList(),
    val loading: Boolean = true,
) {
    /** Distinct categories, most recently used first. */
    val categories: List<String>
        get() = records.sortedByDescending { it.date }
            .map { it.category }
            .distinct()
}

class AccountViewModel(private val repository: AccountRepository) : ViewModel() {

    private val _state = MutableStateFlow(AccountState())
    val state: StateFlow<AccountState> = _state.asStateFlow()

    fun refresh() {
        viewModelScope.launch { reload() }
    }

    fun add(date: LocalDate, amountCents: Long, category: String, note: String = "") = mutate {
        repository.add(date, amountCents, category, note)
    }

    fun update(
        record: AccountRecord,
        date: LocalDate,
        amountCents: Long,
        category: String,
        note: String = "",
    ) = mutate {
        repository.update(record, date, amountCents, category, note)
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
