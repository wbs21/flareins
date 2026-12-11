package com.rrajath.grove.accountfeature.account

import com.rrajath.grove.coreorg.vault.FileStore
import java.time.LocalDate
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import com.flareins.record.AccountOrg
import com.flareins.record.AccountRecord

/**
 * File-backed expenses: one `account.org` in the account store.
 *
 * [mutex] defaults to the store's vault-wide write gate when the host shares
 * one (so accounting cannot race LAN sync or FlareIns' task writes), falling back
 * to the process-wide per-feature lock for standalone stores.
 */
class AccountRepository(
    private val store: FileStore,
    private val mutex: Mutex = store.writeMutex ?: sharedMutex,
) {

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
        /** Shared across standalone repositories so their edits serialize. */
        val sharedMutex = Mutex()
    }
}
