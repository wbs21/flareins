package com.rrajath.grove.vault

import com.flareins.engine.Engine
import com.rrajath.grove.accountfeature.account.AccountOrg
import com.rrajath.grove.accountfeature.account.AccountRecord
import com.rrajath.grove.checkinfeature.checkin.CheckinOrg
import com.rrajath.grove.checkinfeature.checkin.CheckinProject
import com.rrajath.grove.testing.TestGroveApplication
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.LocalDate
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(application = TestGroveApplication::class, sdk = [34])
class VaultBackupTest {

    @Test
    fun `zip contains tasks notes and a manifest`() = runBlocking {
        val root = File(System.getProperty("java.io.tmpdir"), "flareins-backup-${System.nanoTime()}").apply { mkdirs() }
        try {
            val tasksRoot = File(root, "tasks").apply { mkdirs() }
            File(tasksRoot, "inbox.org").writeText("* TODO buy milk\n")
            val notesRoot = File(root, "notes").apply { mkdirs() }
            val engine = Engine(notesRoot, File(root, "index/notes.sqlite"))
            engine.createNote("hello.md", "# Hello\nbody")
            val checkinsRoot = File(root, "checkins").apply { mkdirs() }
            val checkins = JvmFileStore(checkinsRoot)
            checkins.write(
                "reading.org",
                CheckinOrg.render(
                    CheckinProject(
                        fileName = "reading.org",
                        title = "Reading",
                        description = "",
                        order = 1,
                        archived = false,
                        dates = listOf(LocalDate.of(2026, 12, 8)),
                    ),
                ),
            )
            val accountRoot = File(root, "account").apply { mkdirs() }
            val account = JvmFileStore(accountRoot)
            account.write(
                "account.org",
                AccountOrg.render(
                    listOf(
                        AccountRecord(
                            id = "a1b2c3d4",
                            date = LocalDate.of(2026, 12, 8),
                            amountCents = 1250,
                            category = "早餐",
                        ),
                    ),
                ),
            )
            val output = ByteArrayOutputStream()

            val result = VaultBackup.writeZip(
                output,
                JvmFileStore(tasksRoot),
                engine,
                checkins,
                account,
            )

            assertEquals(1, result.tasks)
            assertEquals(1, result.checkins)
            assertEquals(1, result.account)
            assertEquals(1, result.notes)
            val entries = mutableMapOf<String, String>()
            ZipInputStream(ByteArrayInputStream(output.toByteArray())).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    entries[entry.name] = zip.readBytes().toString(Charsets.UTF_8)
                }
            }
            assertEquals("* TODO buy milk\n", entries["tasks/inbox.org"])
            assertTrue(entries.containsKey("checkins/reading.org"))
            assertTrue(entries.containsKey("account/account.org"))
            assertEquals("# Hello\nbody", entries["notes/hello.md"])
            assertTrue(entries.containsKey("backup-manifest.json"))

            // Merge into a tasks store that has since gained an extra file and
            // changed the same undated task. The current version wins, and the
            // file-level conflict mechanism is no longer used.
            File(tasksRoot, "later.org").writeText("* TODO later\n")
            File(tasksRoot, "inbox.org").writeText("* TODO buy milk\nchanged body\n")
            val restoreStream = ByteArrayInputStream(output.toByteArray())
            val restored = VaultBackup.restoreTasksZip(
                restoreStream,
                JvmFileStore(tasksRoot),
                checkins = checkins,
                account = account,
            )
            assertEquals(1, restored.tasks)
            assertEquals(0, restored.conflicts)
            assertEquals("* TODO buy milk\nchanged body\n", File(tasksRoot, "inbox.org").readText())
            assertTrue(File(tasksRoot, "later.org").exists())
            engine.close()
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `task restore keeps the record with the later date`() = runBlocking {
        val root = File(System.getProperty("java.io.tmpdir"), "flareins-task-merge-${System.nanoTime()}")
            .apply { mkdirs() }
        try {
            val tasksRoot = File(root, "tasks").apply { mkdirs() }
            val current = """
                * TODO Buy milk
                DEADLINE: <2026-01-10 Sat>
                current body
            """.trimIndent() + "\n"
            val backup = """
                * TODO Buy milk
                DEADLINE: <2026-02-10 Tue>
                backup body
            """.trimIndent() + "\n"
            File(tasksRoot, "tasks.org").writeText(current)
            val zip = ByteArrayOutputStream()
            ZipOutputStream(zip).use { output ->
                output.putNextEntry(ZipEntry("tasks/tasks.org"))
                output.write(backup.toByteArray(Charsets.UTF_8))
                output.closeEntry()
            }

            val restored = VaultBackup.restoreTasksZip(
                ByteArrayInputStream(zip.toByteArray()),
                JvmFileStore(tasksRoot),
            )

            assertEquals(1, restored.tasks)
            val merged = File(tasksRoot, "tasks.org").readText()
            assertTrue(merged.contains("<2026-02-10 Tue>"))
            assertTrue(merged.contains("backup body"))
            assertTrue("the earlier record must not return", !merged.contains("current body"))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `checkins are backed up and restored with the larger count per day`() = runBlocking {
        val root = File(System.getProperty("java.io.tmpdir"), "flareins-checkins-backup-${System.nanoTime()}")
            .apply { mkdirs() }
        try {
            val tasksRoot = File(root, "tasks").apply { mkdirs() }
            File(tasksRoot, "inbox.org").writeText("* TODO buy milk\n")
            val checkinsRoot = File(root, "checkins").apply { mkdirs() }
            val checkins = JvmFileStore(checkinsRoot)
            val day = LocalDate.of(2026, 12, 8)
            val older = day.minusDays(1)
            checkins.write(
                "reading.org",
                CheckinOrg.render(
                    CheckinProject(
                        fileName = "reading.org",
                        title = "Reading",
                        description = "30 minutes",
                        order = 1,
                        archived = false,
                        dates = listOf(day, day, day, older),
                    ),
                ),
            )
            checkins.write("stray.txt", "not a check-in project")
            val output = ByteArrayOutputStream()

            val exportedFiles = VaultBackup.writeTasksZip(output, JvmFileStore(tasksRoot), checkins)

            assertEquals(2, exportedFiles)
            val entries = mutableMapOf<String, String>()
            ZipInputStream(ByteArrayInputStream(output.toByteArray())).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    entries[entry.name] = zip.readBytes().toString(Charsets.UTF_8)
                }
            }
            assertTrue(entries.containsKey("checkins/reading.org"))
            assertTrue("checkins/stray.txt" !in entries)

            // Current state has fewer check-ins on the same day; restore keeps
            // the larger count instead of summing the two sides.
            checkins.write(
                "reading.org",
                CheckinOrg.render(
                    CheckinProject(
                        fileName = "reading.org",
                        title = "Reading",
                        description = "30 minutes",
                        order = 1,
                        archived = false,
                        dates = listOf(day),
                    ),
                ),
            )
            val restored = VaultBackup.restoreTasksZip(
                ByteArrayInputStream(output.toByteArray()),
                JvmFileStore(tasksRoot),
                checkins = checkins,
            )

            assertEquals(1, restored.checkins)
            val merged = CheckinOrg.parse("reading.org", checkins.read("reading.org"))
            assertEquals(3, merged.countsByDay()[day])
            assertEquals(1, merged.countsByDay()[older])
            assertEquals("Reading", merged.title)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `account restore keeps current versions and adds backup-only records`() = runBlocking {
        val root = File(System.getProperty("java.io.tmpdir"), "flareins-account-backup-${System.nanoTime()}")
            .apply { mkdirs() }
        try {
            val day = LocalDate.of(2026, 12, 8)
            val tasksRoot = File(root, "tasks").apply { mkdirs() }
            val accountRoot = File(root, "account").apply { mkdirs() }
            val account = JvmFileStore(accountRoot)
            account.write(
                "account.org",
                AccountOrg.render(
                    listOf(
                        AccountRecord("a1b2c3d4", day, 1250, "早餐"),
                    ),
                ),
            )
            val backupAccountRoot = File(root, "backup-account").apply { mkdirs() }
            val backupAccount = JvmFileStore(backupAccountRoot)
            backupAccount.write(
                "account.org",
                AccountOrg.render(
                    listOf(
                        AccountRecord("a1b2c3d4", day, 1000, "早餐"),
                        AccountRecord("e5f6g7h8", day.plusDays(1), 800, "交通"),
                    ),
                ),
            )
            backupAccount.write("stray.txt", "not part of the account book")
            val output = ByteArrayOutputStream()
            VaultBackup.writeTasksZip(
                output,
                JvmFileStore(tasksRoot),
                checkins = null,
                account = backupAccount,
            )
            val entries = mutableSetOf<String>()
            ZipInputStream(ByteArrayInputStream(output.toByteArray())).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    entries += entry.name
                }
            }
            assertTrue(entries.contains("account/account.org"))
            assertTrue("account/stray.txt" !in entries)

            val restored = VaultBackup.restoreTasksZip(
                ByteArrayInputStream(output.toByteArray()),
                JvmFileStore(tasksRoot),
                account = account,
            )

            assertEquals(2, restored.account)
            val merged = AccountOrg.parse(account.read("account.org"))
            assertEquals(1250L, merged.first { it.id == "a1b2c3d4" }.amountCents)
            assertEquals(800L, merged.first { it.id == "e5f6g7h8" }.amountCents)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `notes restore adds missing files and preserves differing ones`() = runBlocking {
        val root = File(System.getProperty("java.io.tmpdir"), "flareins-notes-restore-${System.nanoTime()}")
            .apply { mkdirs() }
        val source = Engine(File(root, "source-notes"), File(root, "source-index/notes.sqlite"))
        val target = Engine(File(root, "target-notes"), File(root, "target-index/notes.sqlite"))
        try {
            source.createNote("Existing.md", "backup version")
            source.createNote("New.md", "# New\n")
            source.createNote("Same.md", "same\n")
            source.vault.writeBytes(ByteArrayInputStream(byteArrayOf(7, 8)), "attachments/pic.png")
            val zip = ByteArrayOutputStream()
            VaultBackup.writeNotesZip(zip, source)

            target.createNote("Existing.md", "current version")
            target.createNote("Same.md", "same\n")

            val result = VaultBackup.restoreNotesZip(
                ByteArrayInputStream(zip.toByteArray()),
                target,
            )

            assertEquals(2, result.added)
            assertEquals(1, result.copied)
            assertEquals(1, result.unchanged)
            assertEquals(0, result.skipped)
            assertEquals("current version", target.vault.read("Existing.md"))
            val copy = target.vault.listMarkdownFiles().single { it.contains("(restored") }
            assertEquals("backup version", target.vault.read(copy))
            assertEquals("# New\n", target.vault.read("New.md"))
            assertArrayEquals(byteArrayOf(7, 8), target.vault.readBytes("attachments/pic.png"))
        } finally {
            source.close()
            target.close()
            root.deleteRecursively()
        }
    }

    @Test
    fun `notes restore rejects entries outside the vault`() = runBlocking {
        val root = File(System.getProperty("java.io.tmpdir"), "flareins-notes-unsafe-${System.nanoTime()}")
            .apply { mkdirs() }
        val engine = Engine(File(root, "notes"), File(root, "index/notes.sqlite"))
        try {
            val zip = ByteArrayOutputStream()
            ZipOutputStream(zip).use { output ->
                output.putNextEntry(ZipEntry("notes/../escape.md"))
                output.write("# escape".toByteArray())
                output.closeEntry()
            }

            val result = VaultBackup.restoreNotesZip(ByteArrayInputStream(zip.toByteArray()), engine)

            assertEquals(1, result.skipped)
            assertEquals(0, result.added)
            assertEquals(0, result.copied)
            assertEquals(0, result.unchanged)
            assertEquals(listOf("../escape.md"), result.skippedPaths)
            assertTrue(!File(root, "escape.md").exists())
        } finally {
            engine.close()
            root.deleteRecursively()
        }
    }
}
