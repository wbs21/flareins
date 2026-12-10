package com.rrajath.grove.accountfeature.account

import com.rrajath.grove.coreorg.vault.FileStore
import java.time.LocalDate
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** File-backed expenses: one `account.org` in the account store. */
class AccountRepository(private val store: FileStore) {

    suspend fun load(): List<AccountRecord> = mutex.withLock { loadUnlocked() }

    suspend fun add(
        date: LocalDate,
        amountCents: Long,
        category: String,
        note: String = "",
    ): AccountRecord = mutex.withLock {
        require(amountCents > 0) { "Amount must be positive" }
        val normalized = AccountOrg.normalizeCategory(category)
        require(normalized.isNotEmpty()) { "Category must not be empty" }
        val records = loadUnlocked()
        val record = AccountRecord(
            id = AccountOrg.newId(records.mapTo(mutableSetOf()) { it.id }),
            date = date,
            amountCents = amountCents,
            category = normalized,
            note = AccountOrg.normalizeNote(note),
        )
        write(records + record)
        record
    }

    suspend fun update(
        record: AccountRecord,
        date: LocalDate,
        amountCents: Long,
        category: String,
        note: String = "",
    ) = mutex.withLock {
        require(amountCents > 0) { "Amount must be positive" }
        val normalized = AccountOrg.normalizeCategory(category)
        require(normalized.isNotEmpty()) { "Category must not be empty" }
        val records = loadUnlocked().map {
            if (it.id == record.id) {
                it.copy(
                    date = date,
                    amountCents = amountCents,
                    category = normalized,
                    note = AccountOrg.normalizeNote(note),
                )
            } else {
                it
            }
        }
        write(records)
    }

    suspend fun delete(record: AccountRecord) = mutex.withLock {
        write(loadUnlocked().filterNot { it.id == record.id })
    }

    private suspend fun loadUnlocked(): List<AccountRecord> {
        val text = runCatching { store.read(AccountOrg.FILE_NAME) }
            .getOrElse {
                runCatching {
                    store.openInput(AccountOrg.FILE_NAME).use {
                        it.readBytes().toString(Charsets.UTF_8)
                    }
                }.getOrDefault("")
            }
        return AccountOrg.parse(text)
    }

    private suspend fun write(records: List<AccountRecord>) {
        if (!store.exists(AccountOrg.FILE_NAME)) store.create(AccountOrg.FILE_NAME)
        store.write(AccountOrg.FILE_NAME, AccountOrg.render(records))
    }

    private companion object {
        /** Shared across the home and dialog repositories so edits serialize. */
        val mutex = Mutex()
    }
}
