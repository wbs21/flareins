package com.rrajath.grove.vault

import com.flareins.engine.Engine
import com.rrajath.grove.testing.TestGroveApplication
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipInputStream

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
}
