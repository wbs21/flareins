package com.rrajath.grove.accountfeature.account

import com.rrajath.grove.accountfeature.testing.TestFileStore
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AccountRepositoryTest {

    @Test
    fun `add update delete and normalize purposes`() = runBlocking {
        val store = TestFileStore()
        val repo = AccountRepository(store)
        val day = LocalDate.of(2026, 12, 8)

        val breakfast = repo.add(day, 314, "早餐 咖啡")
        val transit = repo.add(day.plusDays(1), 800, "交通：地铁")

        assertEquals("早餐-咖啡", breakfast.purpose)
        assertEquals(2, repo.load().size)
        assertTrue(store.contains(AccountOrg.FILE_NAME))

        repo.update(breakfast, day.plusDays(2), 500, "午餐：同事")
        val updated = repo.load().first { it.id == breakfast.id }
        assertEquals(day.plusDays(2), updated.date)
        assertEquals(500L, updated.amountCents)
        assertEquals("午餐-同事", updated.purpose)

        repo.delete(transit)
        assertEquals(listOf(breakfast.id), repo.load().map { it.id })
    }
}
