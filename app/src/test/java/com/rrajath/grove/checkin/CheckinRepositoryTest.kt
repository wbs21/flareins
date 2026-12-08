package com.rrajath.grove.checkin

import com.rrajath.grove.vault.JvmFileStore
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.LocalDate

class CheckinRepositoryTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun repository() = CheckinRepository(JvmFileStore(tmp.root, skipAttachShards = true))

    @Test
    fun `a leading-dot title still creates a visible project`() = runBlocking {
        val repo = repository()
        val name = repo.create(".hidden", "")

        assertEquals("hidden.org", name)
        assertEquals(listOf(name), repo.list().map { it.fileName })
    }

    @Test
    fun `archived projects do not take slots in active ordering`() = runBlocking {
        val repo = repository()
        val first = repo.create("First", "")
        val archived = repo.create("Archived", "")
        val last = repo.create("Last", "")

        repo.setArchived(archived, true)
        repo.move(last, -1)

        val active = repo.list().filterNot { it.archived }
        assertEquals(listOf(last, first), active.map { it.fileName })
        assertTrue(repo.get(archived)!!.archived)
    }

    @Test
    fun `create update add remove and order`() = runBlocking {
        val repo = repository()
        val first = repo.create("Reading", "30 minutes")
        val second = repo.create("Running", "5 km")
        val day = LocalDate.of(2026, 12, 8)

        repo.addCheckin(first, day)
        repo.addCheckin(first, day)
        repo.addCheckin(first, day.minusDays(1))
        var project = repo.get(first)!!
        assertEquals(3, project.totalCount)
        assertEquals(2, project.countsByDay()[day])

        repo.removeCheckin(first, day, count = 1)
        project = repo.get(first)!!
        assertEquals(1, project.countsByDay()[day])
        assertEquals(2, project.totalCount)

        repo.update(first, "Reading more", "45 minutes")
        assertEquals("Reading more", repo.get(first)!!.title)
        assertEquals(first, repo.get(first)!!.fileName)

        var projects = repo.list()
        assertEquals(listOf(first, second), projects.map { it.fileName })
        repo.move(second, -1)
        projects = repo.list()
        assertEquals(listOf(second, first), projects.map { it.fileName })
        assertEquals(1, projects.first().order)

        repo.setArchived(second, true)
        assertTrue(repo.get(second)!!.archived)
        repo.delete(second)
        assertFalse(repo.get(second) != null)
    }
}
