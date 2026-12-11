package com.rrajath.grove.vault

import androidx.test.core.app.ApplicationProvider
import com.rrajath.grove.GroveApplication
import com.rrajath.grove.testing.TestGroveApplication
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(application = TestGroveApplication::class, sdk = [34])
class SafVaultTest {

    @Test
    fun `ensureChild creates missing library folders in an existing vault`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<GroveApplication>()
        val root = File(context.cacheDir, "saf-existing-vault-${System.nanoTime()}").apply { mkdirs() }
        File(root, "FlareIns/tasks").mkdirs()
        File(root, "FlareIns/notes").mkdirs()
        FakeDocumentsProvider.install(root)
        try {
            val flare = SafVault.ensureChild(context, FakeDocumentsProvider.treeUri(), "FlareIns")
            assertNotNull(flare)
            val checkins = SafVault.ensureChild(context, FakeDocumentsProvider.treeUri(), flare!!, "checkins")
            val account = SafVault.ensureChild(context, FakeDocumentsProvider.treeUri(), flare, "account")

            assertNotNull(checkins)
            assertEquals("${FakeDocumentsProvider.ROOT_ID}/FlareIns/checkins", checkins)
            assertEquals("${FakeDocumentsProvider.ROOT_ID}/FlareIns/account", account)
            assertTrue(File(root, "FlareIns/checkins").isDirectory)
            assertTrue(File(root, "FlareIns/account").isDirectory)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `vault migration carries check-ins in both directions`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<GroveApplication>()
        val root = File(context.cacheDir, "saf-checkin-migration-${System.nanoTime()}").apply { mkdirs() }
        val privateRoot = File(context.cacheDir, "private-checkin-migration-${System.nanoTime()}")
        FakeDocumentsProvider.install(root)
        try {
            val roots = SafVault.prepare(context, FakeDocumentsProvider.treeUri(), "FlareIns")!!
            val tasks = File(privateRoot, "tasks").apply { mkdirs() }
            val notes = File(privateRoot, "notes").apply { mkdirs() }
            val checkins = File(privateRoot, "checkins").apply { mkdirs() }
            val account = File(privateRoot, "account").apply { mkdirs() }
            File(tasks, "inbox.org").writeText("* TODO private\n")
            File(notes, "Hello.md").writeText("# Hello\n")
            File(checkins, "reading.org").writeText("#+TITLE: Reading\n- [2026-12-08]\n")
            File(account, "account.org").writeText("#+TITLE: Account\n")

            assertTrue(
                VaultMigration.privateToSaf(context, roots, tasks, notes, checkins, account),
            )
            assertEquals("* TODO private\n", File(root, "FlareIns/tasks/inbox.org").readText())
            assertEquals("# Hello\n", File(root, "FlareIns/notes/Hello.md").readText())
            assertEquals(
                "#+TITLE: Reading\n- [2026-12-08]\n",
                File(root, "FlareIns/checkins/reading.org").readText(),
            )
            assertEquals("#+TITLE: Account\n", File(root, "FlareIns/account/account.org").readText())

            val restoredRoot = File(privateRoot, "restored")
            val restoredTasks = File(restoredRoot, "tasks")
            val restoredNotes = File(restoredRoot, "notes")
            val restoredCheckins = File(restoredRoot, "checkins")
            val restoredAccount = File(restoredRoot, "account")
            assertTrue(
                VaultMigration.safToPrivate(
                    context,
                    roots,
                    restoredTasks,
                    restoredNotes,
                    restoredCheckins,
                    restoredAccount,
                ),
            )
            assertEquals("* TODO private\n", File(restoredTasks, "inbox.org").readText())
            assertEquals("# Hello\n", File(restoredNotes, "Hello.md").readText())
            assertEquals(
                "#+TITLE: Reading\n- [2026-12-08]\n",
                File(restoredCheckins, "reading.org").readText(),
            )
            assertEquals("#+TITLE: Account\n", File(restoredAccount, "account.org").readText())
        } finally {
            root.deleteRecursively()
            privateRoot.deleteRecursively()
        }
    }

    @Test
    fun `prepare creates scoped task, note, check-in and account trees under the picked root`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<GroveApplication>()
        val root = File(context.cacheDir, "saf-vault-${System.nanoTime()}").apply { mkdirs() }
        FakeDocumentsProvider.install(root)
        try {
            val roots = SafVault.prepare(context, FakeDocumentsProvider.treeUri(), "FlareIns")
            assertNotNull(roots)
            assertEquals("${FakeDocumentsProvider.ROOT_ID}/FlareIns/tasks", roots!!.tasksDocId)
            assertEquals("${FakeDocumentsProvider.ROOT_ID}/FlareIns/notes", roots.notesDocId)
            assertEquals("${FakeDocumentsProvider.ROOT_ID}/FlareIns/checkins", roots.checkinsDocId)
            assertEquals("${FakeDocumentsProvider.ROOT_ID}/FlareIns/account", roots.accountDocId)
            assertTrue(File(root, "FlareIns/tasks").isDirectory)
            assertTrue(File(root, "FlareIns/notes").isDirectory)
            assertTrue(File(root, "FlareIns/checkins").isDirectory)
            assertTrue(File(root, "FlareIns/account").isDirectory)

            val tasks = SafFileStore(
                context,
                roots.root,
                rootDocIdOverride = roots.tasksDocId,
                skipAttachShards = false,
            )
            tasks.create("inbox.org")
            tasks.write("inbox.org", "* TODO scoped\n")
            assertEquals("* TODO scoped\n", File(root, "FlareIns/tasks/inbox.org").readText())
            assertTrue(tasks.list().none { it.name.startsWith("notes/") })

            val notes = SafNoteVaultBackend(context, roots.root, roots.notesDocId)
            val engine = com.flareins.engine.Engine(
                vaultRoot = File(root, "placeholder"),
                indexFile = File(root, "index/notes.sqlite"),
                backend = notes,
                recoveryRoot = File(root, "recovery"),
            )
            engine.createNote("Hello.md", "# Hello\nbody")
            assertEquals("# Hello\nbody", File(root, "FlareIns/notes/Hello.md").readText())
            assertEquals(listOf("Hello.md"), engine.vault.listMarkdownFiles())
            val syncFiles = com.flareins.app.lan.LanFileOps(context, { engine }, { true })
            assertTrue(syncFiles.manifest().containsKey("Hello.md"))
            assertTrue(syncFiles.stateRoot().path.startsWith(context.filesDir.path))
            engine.close()
        } finally {
            root.deleteRecursively()
        }
    }
}
