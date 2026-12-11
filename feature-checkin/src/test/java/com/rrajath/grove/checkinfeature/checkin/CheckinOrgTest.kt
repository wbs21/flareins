package com.rrajath.grove.checkinfeature.checkin

import com.rrajath.grove.coreorg.org.CanonicalContent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class CheckinOrgTest {

    private val day1 = LocalDate.of(2026, 12, 8)
    private val day2 = LocalDate.of(2026, 12, 7)

    @Test
    fun `parser reads metadata and repeated dates`() {
        val text = """
            #+TITLE: Reading
            #+DESCRIPTION: 30 minutes
            #+ORDER: 7
            #+ARCHIVED: true

            * 2026-12
            - [2026-12-08]
            - [2026-12-08]
            - [2026-12-07]
        """.trimIndent()

        val project = CheckinOrg.parse("reading.org", text)

        assertEquals("Reading", project.title)
        assertEquals("30 minutes", project.description)
        assertEquals(7, project.order)
        assertTrue(project.archived)
        assertEquals(listOf(day1, day1, day2), project.dates)
        assertEquals(3, project.totalCount)
        assertEquals(2, project.countsByDay()[day1])
    }

    @Test
    fun `render groups months descending and keeps duplicate dates`() {
        val project = CheckinProject(
            fileName = "reading.org",
            title = "Reading",
            description = "30 minutes",
            order = 2,
            archived = false,
            dates = listOf(day1, day1, day2),
        )

        val text = CheckinOrg.render(project)

        assertTrue(text.contains("#+TITLE: Reading"))
        assertTrue(text.contains("* 2026-12"))
        assertEquals(2, Regex("- \\[2026-12-08]").findAll(text).count())
        assertEquals(project, CheckinOrg.parse("reading.org", text))
    }

    @Test
    fun `merge keeps the filename as the title fallback`() {
        val current = """
            * 2026-12
            - [2026-12-08]
        """.trimIndent()
        val backup = """
            * 2026-12
            - [2026-12-08]
            - [2026-12-08]
        """.trimIndent()

        val merged = CheckinOrg.parse(
            "reading.org",
            CheckinOrg.mergeByTotal(backup, current, "reading.org"),
        )

        assertEquals("reading", merged.title)
        assertEquals(2, merged.countsByDay()[day1])
    }

    @Test
    fun `merge keeps the project with more total check-ins`() {
        val current = """
            * 2026-12
            - [2026-12-08]
            - [2026-12-08]
            - [2026-12-08]
            - [2026-12-07]
        """.trimIndent()
        val backup = """
            * 2026-12
            - [2026-12-08]
            - [2026-12-08]
            - [2026-12-06]
        """.trimIndent()

        val merged = CheckinOrg.mergeByTotal(backup, current, "reading.org")

        assertEquals(current, merged)
    }

    @Test
    fun `merge takes the backup when it has more total check-ins`() {
        val current = """
            * 2026-12
            - [2026-12-08]
            - [2026-12-08]
            - [2026-12-07]
        """.trimIndent()
        val backup = """
            * 2026-12
            - [2026-12-08]
            - [2026-12-08]
            - [2026-12-08]
            - [2026-12-06]
        """.trimIndent()

        val merged = CheckinOrg.mergeByTotal(backup, current, "reading.org")

        assertEquals(backup, merged)
    }

    @Test
    fun `merge keeps the current project on a tie`() {
        val current = """
            * 2026-12
            - [2026-12-08]
            - [2026-12-07]
        """.trimIndent()
        val backup = """
            * 2026-12
            - [2026-12-08]
            - [2026-12-06]
        """.trimIndent()

        val merged = CheckinOrg.mergeByTotal(backup, current, "reading.org")

        assertEquals(current, merged)
    }

    @Test
    fun `sync merge keeps the project with more check-ins in either argument order`() {
        val fewer = """
            * 2026-12
            - [2026-12-08]
            - [2026-12-07]
        """.trimIndent()
        val more = """
            * 2026-12
            - [2026-12-08]
            - [2026-12-08]
            - [2026-12-06]
        """.trimIndent()

        assertEquals(more, CheckinOrg.mergeForSync(fewer, more))
        assertEquals(more, CheckinOrg.mergeForSync(more, fewer))
    }

    @Test
    fun `sync merge breaks a count tie deterministically`() {
        val a = """
            * 2026-12
            - [2026-12-08]
            - [2026-12-07]
        """.trimIndent()
        val b = """
            * 2026-12
            - [2026-12-08]
            - [2026-12-06]
        """.trimIndent()

        val ab = CheckinOrg.mergeForSync(a, b)
        val ba = CheckinOrg.mergeForSync(b, a)

        assertEquals(ab, ba)
        assertEquals(CanonicalContent.sortedFirst(a, b), ab)
    }
}
