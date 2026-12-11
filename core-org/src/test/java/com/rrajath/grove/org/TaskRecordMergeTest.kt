package com.rrajath.grove.coreorg.org

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskRecordMergeTest {

    @Test
    fun `a backup record with a later date replaces the current one`() {
        val current = """
            * TODO Buy milk
            DEADLINE: <2026-01-10 Sat>
            old body
        """.trimIndent() + "\n"
        val backup = """
            * TODO Buy milk
            DEADLINE: <2026-02-10 Tue>
            newer body
        """.trimIndent() + "\n"

        val result = TaskRecordMerge.merge(current, backup)

        assertEquals(1, result.replaced)
        assertEquals(0, result.added)
        assertTrue(result.text.contains("newer body"))
        assertFalse(result.text.contains("old body"))
        assertTrue(result.text.contains("<2026-02-10 Tue>"))
    }

    @Test
    fun `a current record with a later date wins and backup-only records are appended`() {
        val current = """
            * TODO Buy milk
            DEADLINE: <2026-03-10 Tue>
            current body
        """.trimIndent() + "\n"
        val backup = """
            * TODO Buy milk
            DEADLINE: <2026-02-10 Tue>
            older body
            * TODO Walk
            SCHEDULED: <2026-02-11 Wed>
        """.trimIndent() + "\n"

        val result = TaskRecordMerge.merge(current, backup)

        assertEquals(0, result.replaced)
        assertEquals(1, result.added)
        assertTrue(result.text.contains("current body"))
        assertFalse(result.text.contains("older body"))
        assertTrue(result.text.contains("* TODO Walk"))
    }

    @Test
    fun `records match by stable id even when the title changed`() {
        val current = """
            * TODO Old title
            CLOSED: [2026-01-01 Thu 10:00]
            :PROPERTIES:
            :ID: task-1
            :END:
        """.trimIndent() + "\n"
        val backup = """
            * DONE New title
            CLOSED: [2026-02-01 Sun 10:00]
            :PROPERTIES:
            :ID: task-1
            :END:
        """.trimIndent() + "\n"

        val result = TaskRecordMerge.merge(current, backup)

        assertEquals(1, result.replaced)
        assertTrue(result.text.contains("New title"))
        assertFalse(result.text.contains("Old title"))
    }

    @Test
    fun `a record with dates beats an undated version`() {
        val current = """
            * TODO Buy milk
            no dates yet
        """.trimIndent() + "\n"
        val backup = """
            * TODO Buy milk
            :PROPERTIES:
            :CREATED: [2026-01-01 Thu]
            :END:
            dated version
        """.trimIndent() + "\n"

        val result = TaskRecordMerge.merge(current, backup)

        assertEquals(1, result.replaced)
        assertTrue(result.text.contains("dated version"))
    }

    @Test
    fun `when neither side has a date the current version wins`() {
        val current = """
            * TODO Buy milk
            current body
        """.trimIndent() + "\n"
        val backup = """
            * TODO Buy milk
            backup body
        """.trimIndent() + "\n"

        val result = TaskRecordMerge.merge(current, backup)

        assertEquals(0, result.replaced)
        assertEquals(0, result.added)
        assertEquals(current, result.text)
    }

    @Test
    fun `duplicate titles without ids are matched in order`() {
        val current = """
            * TODO Errand
            DEADLINE: <2026-01-01 Thu>
            first current
            * TODO Errand
            DEADLINE: <2026-01-01 Thu>
            second current
        """.trimIndent() + "\n"
        val backup = """
            * TODO Errand
            DEADLINE: <2026-02-01 Sun>
            first backup
            * TODO Errand
            DEADLINE: <2026-03-01 Sun>
            second backup
        """.trimIndent() + "\n"

        val result = TaskRecordMerge.merge(current, backup)

        assertEquals(2, result.replaced)
        assertTrue(result.text.contains("first backup"))
        assertTrue(result.text.contains("second backup"))
        assertFalse(result.text.contains("first current"))
    }

    @Test
    fun `a later nested record date keeps the whole winning subtree`() {
        val current = """
            * TODO Project
            ** TODO Child
            DEADLINE: <2026-01-01 Thu>
            current child
        """.trimIndent() + "\n"
        val backup = """
            * TODO Project
            ** TODO Child
            DEADLINE: <2026-02-01 Sun>
            backup child
        """.trimIndent() + "\n"

        val result = TaskRecordMerge.merge(current, backup)

        assertEquals(1, result.replaced)
        assertTrue(result.text.contains("backup child"))
        assertFalse(result.text.contains("current child"))
    }

    @Test
    fun `blank current file takes the backup verbatim`() {
        val backup = "* TODO Buy milk\nDEADLINE: <2026-02-10 Tue>\n"
        assertEquals(backup, TaskRecordMerge.merge("", backup).text)
    }

    @Test
    fun `sync merge is commutative and picks the later business date`() {
        val older = """
            * TODO Buy milk
            DEADLINE: <2026-01-10 Sat>
            older body
        """.trimIndent() + "\n"
        val newer = """
            * TODO Buy milk
            DEADLINE: <2026-02-10 Tue>
            newer body
        """.trimIndent() + "\n"

        val ab = TaskRecordMerge.mergeForSync(older, newer).text
        val ba = TaskRecordMerge.mergeForSync(newer, older).text

        assertEquals(ab, ba)
        assertTrue(ab.contains("newer body"))
        assertFalse(ab.contains("older body"))
    }

    @Test
    fun `sync merge breaks a date tie by canonical content hash`() {
        val a = "* TODO Buy milk\nalpha body\n"
        val b = "* TODO Buy milk\nbeta body\n"

        val ab = TaskRecordMerge.mergeForSync(a, b).text
        val ba = TaskRecordMerge.mergeForSync(b, a).text

        assertEquals(ab, ba)
        val expected = if (CanonicalContent.sha256(a) <= CanonicalContent.sha256(b)) "alpha" else "beta"
        assertTrue(ab.contains(expected))
    }

    @Test
    fun `sync merge keeps records that exist on only one side`() {
        val a = "* TODO Buy milk\n"
        val b = "* TODO Walk\n"

        val merged = TaskRecordMerge.mergeForSync(a, b).text

        assertTrue(merged.contains("Buy milk"))
        assertTrue(merged.contains("Walk"))
        assertEquals(merged, TaskRecordMerge.mergeForSync(b, a).text)
    }

    @Test
    fun `sync merge deletes a baselined record that is missing on the other side`() {
        val base = "* TODO Buy milk\n"
        val local = "* TODO Walk\n"
        val remote = "* TODO Buy milk\n"

        val merged = TaskRecordMerge.mergeForSync(base, local, remote).text

        assertFalse(merged.contains("Buy milk"))
        assertTrue(merged.contains("Walk"))
    }

    @Test
    fun `sync merge lets a modified record survive the other side's deletion`() {
        val base = "* TODO Buy milk\n"
        val local = "* TODO Buy milk\nDEADLINE: <2026-02-10 Tue>\nlocal edit\n"
        val remote = "* TODO Walk\n"

        val merged = TaskRecordMerge.mergeForSync(base, local, remote).text

        assertTrue(merged.contains("local edit"))
        assertTrue(merged.contains("Walk"))
    }

    @Test
    fun `sync merge keeps a remote edit when the local side deleted the record`() {
        val base = "* TODO Buy milk\n"
        val local = "* TODO Walk\n"
        val remote = "* TODO Buy milk\nDEADLINE: <2026-02-10 Tue>\nremote edit\n"

        val merged = TaskRecordMerge.mergeForSync(base, local, remote).text

        assertTrue(merged.contains("remote edit"))
        assertTrue(merged.contains("Walk"))
    }
}
