package com.rrajath.grove.settings.backup

import com.flareins.engine.Engine
import com.rrajath.grove.coreorg.vault.FileStore
import com.rrajath.grove.coreorg.vault.JvmFileStore
import com.rrajath.grove.testing.TestGroveApplication
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = TestGroveApplication::class, sdk = [34])
class VaultRestoreServiceTest {

    @Test
    fun `restore applies tasks and notes then removes the temporary archive`() = runBlocking {
        val root = File(System.getProperty("java.io.tmpdir"), "flareins-restore-service-${System.nanoTime()}")
            .apply { mkdirs() }
        val engine = Engine(File(root, "notes"), File(root, "index/notes.sqlite"))
        try {
            val tasksRoot = File(root, "tasks").apply { mkdirs() }
            val checkinsRoot = File(root, "checkins").apply { mkdirs() }
            val accountRoot = File(root, "account").apply { mkdirs() }
            val tasks = JvmFileStore(tasksRoot)
            val checkins = JvmFileStore(checkinsRoot)
            val account = JvmFileStore(accountRoot)
            val safetyDir = File(root, "safety").apply { mkdirs() }
            repeat(6) { index ->
                File(safetyDir, "auto-before-restore-2020010${index + 1}-000000.zip").writeText("old")
            }
            val archive = File(root, "restore.zip")
            ZipOutputStream(archive.outputStream()).use { zip ->
                zip.putNextEntry(ZipEntry("tasks/inbox.org"))
                zip.write("* TODO buy milk\n".toByteArray())
                zip.closeEntry()
                zip.putNextEntry(ZipEntry("notes/hello.md"))
                zip.write("# Hello\n".toByteArray())
                zip.closeEntry()
            }
            val plan = RestorePlan(
                point = BackupPoint("id", "test.zip", BackupPointKind.FULL, 1L),
                archive = archive,
                tasks = 1,
                checkins = 0,
                account = 0,
                notes = 1,
                complete = true,
            )
            val service = VaultRestoreService(
                tasks = { tasks },
                checkins = { checkins },
                account = { account },
                notes = { engine },
                notesDir = { "" },
                safetyDirectory = safetyDir,
            )

            val result = service.restorePlan(plan)

            assertEquals(1, result.tasks)
            assertEquals("* TODO buy milk\n", tasks.read("inbox.org"))
            assertEquals("# Hello\n", engine.vault.read("hello.md"))
            assertEquals(5, safetyDir.listFiles()!!.size)
            assertTrue(safetyDir.listFiles()!!.any { it.name.startsWith("auto-before-restore-") && it.readText() != "old" })
            assertFalse(archive.exists())
        } finally {
            engine.close()
            root.deleteRecursively()
        }
    }
    @Test
    fun `an incomplete plan is rejected and its temporary archive removed`() = runBlocking {
        val root = File(System.getProperty("java.io.tmpdir"), "flareins-restore-incomplete-${System.nanoTime()}")
            .apply { mkdirs() }
        try {
            val archive = File(root, "restore.zip").apply { writeText("incomplete") }
            val plan = RestorePlan(
                point = BackupPoint("id", "test.zip", BackupPointKind.FULL, 1L),
                archive = archive,
                tasks = 0,
                checkins = 0,
                account = 0,
                notes = 0,
                complete = false,
            )
            val service = VaultRestoreService(
                tasks = { error("tasks must not be touched") },
                checkins = { error("check-ins must not be touched") },
                account = { error("accounting must not be touched") },
                notes = { error("notes must not be touched") },
                notesDir = { "" },
                safetyDirectory = File(root, "safety"),
            )
            var failed = false
            try {
                service.restorePlan(plan)
            } catch (_: IllegalStateException) {
                failed = true
            }
            assertTrue(failed)
            assertFalse(archive.exists())
        } finally {
            root.deleteRecursively()
        }
    }

}
