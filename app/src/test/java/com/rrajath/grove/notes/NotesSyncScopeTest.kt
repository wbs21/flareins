package com.rrajath.grove.notes

import androidx.test.core.app.ApplicationProvider
import com.flareins.app.lan.LanFileOps
import com.rrajath.grove.GroveApplication
import com.rrajath.grove.testing.TestGroveApplication
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(application = TestGroveApplication::class, sdk = [34])
class NotesSyncScopeTest {

    @Test
    fun `the sync engine is rooted at notes and never sees tasks`() {
        val app = ApplicationProvider.getApplicationContext<GroveApplication>()

        assertEquals(File(app.filesDir, "flareins/vault/notes"), app.notesRoot)
        assertEquals(File(app.filesDir, "flareins/vault/tasks"), app.tasksRoot)
        assertEquals("notes", app.notesEngine.vault.root.name)
        assertEquals("tasks", app.tasksRoot.name)
    }

    @Test
    fun `the sync manifest never contains task files`() {
        val app = ApplicationProvider.getApplicationContext<GroveApplication>()
        app.tasksRoot.mkdirs()
        app.notesRoot.mkdirs()
        File(app.tasksRoot, "inbox.org").writeText("* TODO not synced\n")
        File(app.notesRoot, "sync-test.md").writeText("# Sync test\n")

        val ops = LanFileOps(app, { app.notesEngine }, { true })
        val manifest = ops.manifest(app.notesRoot)

        assertTrue(manifest.containsKey("sync-test.md"))
        assertFalse(manifest.keys.any { it.startsWith("tasks/") || it.endsWith(".org") })
    }
}
