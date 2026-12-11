package com.rrajath.grove.accountfeature.account

import com.rrajath.grove.coreorg.vault.JvmFileStore
import com.rrajath.grove.coreorg.vault.SharedWriteGateFileStore
import java.io.File
import java.time.LocalDate
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import com.flareins.record.AccountOrg

class AccountRepositoryTest {

    @get:Rule val tmp = TemporaryFolder()

    @Test
    fun `add update delete normalize categories and keep notes`() = runBlocking {
        val store = JvmFileStore(tmp.root)
        val repo = AccountRepository(store)
        val day = LocalDate.of(2026, 12, 8)

        val breakfast = repo.add(day, 314, "早餐 咖啡", "豆浆油条")
        val transit = repo.add(day.plusDays(1), 800, "交通：地铁")

        assertEquals("早餐-咖啡", breakfast.category)
        assertEquals(2, repo.load().size)
        assertTrue(File(tmp.root, AccountOrg.FILE_NAME).isFile)

        repo.update(breakfast, day.plusDays(2), 500, "午餐：同事", "同事聚餐")
        val updated = repo.load().first { it.id == breakfast.id }
        assertEquals(day.plusDays(2), updated.date)
        assertEquals(500L, updated.amountCents)
        assertEquals("午餐-同事", updated.category)
        assertEquals("同事聚餐", updated.note)

        repo.delete(transit)
        assertEquals(listOf(breakfast.id), repo.load().map { it.id })
    }

    @Test
    fun `write waits for the store's shared vault gate`() = runBlocking {
        val gate = Mutex()
        val store = SharedWriteGateFileStore(JvmFileStore(tmp.root), gate)
        val repo = AccountRepository(store)
        var finished = false

        gate.withLock {
            launch {
                repo.add(LocalDate.of(2026, 12, 9), 100, "Coffee")
                finished = true
            }
            yield()
            assertFalse("write must not run while the vault gate is held", finished)
        }
        yield()
        assertTrue("write runs after the vault gate is released", finished)
    }
}
