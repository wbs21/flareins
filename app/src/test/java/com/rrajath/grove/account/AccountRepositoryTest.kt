package com.rrajath.grove.account

import com.rrajath.grove.vault.JvmFileStore
import java.io.File
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AccountRepositoryTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun repository() = AccountRepository(JvmFileStore(tmp.root, skipAttachShards = true))

    @Test
    fun `add update delete and normalize purposes`() = runBlocking {
        val repo = repository()
        val day = LocalDate.of(2026, 12, 8)

        val breakfast = repo.add(day, 314, "早餐 咖啡")
        val transit = repo.add(day.plusDays(1), 800, "交通：地铁")

        assertEquals("早餐-咖啡", breakfast.purpose)
        assertEquals(2, repo.load().size)
        assertTrue(File(tmp.root, AccountOrg.FILE_NAME).isFile)

        repo.update(breakfast, day.plusDays(2), 500, "午餐：同事")
        val updated = repo.load().first { it.id == breakfast.id }
        assertEquals(day.plusDays(2), updated.date)
        assertEquals(500L, updated.amountCents)
        assertEquals("午餐-同事", updated.purpose)

        repo.delete(transit)
        assertEquals(listOf(breakfast.id), repo.load().map { it.id })
    }
}
