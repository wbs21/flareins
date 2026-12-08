package com.rrajath.grove.vault

import com.flareins.engine.Engine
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
            val output = ByteArrayOutputStream()

            val result = VaultBackup.writeZip(
                output,
                JvmFileStore(tasksRoot),
                engine,
            )

            assertEquals(1, result.tasks)
            assertEquals(1, result.notes)
            val entries = mutableMapOf<String, String>()
            ZipInputStream(ByteArrayInputStream(output.toByteArray())).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    entries[entry.name] = zip.readBytes().toString(Charsets.UTF_8)
                }
            }
            assertEquals("* TODO buy milk\n", entries["tasks/inbox.org"])
            assertEquals("# Hello\nbody", entries["notes/hello.md"])
            assertTrue(entries.containsKey("backup-manifest.json"))

            // Merge into a tasks store that has since gained an extra file and
            // changed the same task. The old version must be preserved.
            File(tasksRoot, "later.org").writeText("* TODO later\n")
            File(tasksRoot, "inbox.org").writeText("* TODO changed\n")
            val conflicts = File(root, "conflicts")
            val restoreStream = ByteArrayInputStream(output.toByteArray())
            val restored = VaultBackup.restoreTasksZip(
                restoreStream,
                JvmFileStore(tasksRoot),
                conflictRoot = conflicts,
            )
            assertEquals(1, restored.tasks)
            assertEquals(1, restored.conflicts)
            assertEquals("* TODO changed\n", File(conflicts, "tasks/inbox.org").readText())
            assertEquals("* TODO buy milk\n", File(tasksRoot, "inbox.org").readText())
            assertTrue(File(tasksRoot, "later.org").exists())
            engine.close()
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
