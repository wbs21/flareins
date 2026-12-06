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
    fun `prepare creates scoped task and note trees under the picked root`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<GroveApplication>()
        val root = File(context.cacheDir, "saf-vault-${System.nanoTime()}").apply { mkdirs() }
        FakeDocumentsProvider.install(root)
        try {
            val roots = SafVault.prepare(context, FakeDocumentsProvider.treeUri())
            assertNotNull(roots)
            assertEquals("${FakeDocumentsProvider.ROOT_ID}/tasks", roots!!.tasksDocId)
            assertEquals("${FakeDocumentsProvider.ROOT_ID}/notes", roots.notesDocId)
            assertTrue(File(root, "tasks").isDirectory)
            assertTrue(File(root, "notes").isDirectory)

            val tasks = SafFileStore(
                context,
                roots.root,
                rootDocIdOverride = roots.tasksDocId,
                skipAttachShards = false,
            )
            tasks.create("inbox.org")
            tasks.write("inbox.org", "* TODO scoped\n")
            assertEquals("* TODO scoped\n", File(root, "tasks/inbox.org").readText())
            assertTrue(tasks.list().none { it.name.startsWith("notes/") })

            val notes = SafNoteVaultBackend(context, roots.root, roots.notesDocId)
            val engine = com.flareins.engine.Engine(
                vaultRoot = File(root, "placeholder"),
                indexFile = File(root, "index/notes.sqlite"),
                backend = notes,
                recoveryRoot = File(root, "recovery"),
            )
            engine.createNote("Hello.md", "# Hello\nbody")
            assertEquals("# Hello\nbody", File(root, "notes/Hello.md").readText())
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
