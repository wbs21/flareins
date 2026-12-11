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
    fun `the notes engine is rooted at the whole vault`() {
        val app = ApplicationProvider.getApplicationContext<GroveApplication>()

        assertEquals(File(app.filesDir, "flareins/vault/FlareIns/notes"), app.notesRoot)
        assertEquals(File(app.filesDir, "flareins/vault/FlareIns/tasks"), app.tasksRoot)
        assertEquals(File(app.filesDir, "flareins/vault"), app.notesEngine.vault.root)
        assertEquals("tasks", app.tasksRoot.name)
        assertEquals("FlareIns/notes", app.notesDirRelative)
    }

    @Test
    fun `the sync manifest covers the whole vault and skips technical folders`() {
        val app = ApplicationProvider.getApplicationContext<GroveApplication>()
        val projects = File(app.vaultRoot, "Projects").apply { mkdirs() }
        val assets = File(app.vaultRoot, "Assets").apply { mkdirs() }
        val obsidian = File(app.vaultRoot, ".obsidian").apply { mkdirs() }
        app.tasksRoot.mkdirs()
        app.notesRoot.mkdirs()
        File(app.tasksRoot, "inbox.org").writeText("* TODO synced\n")
        File(app.notesRoot, "sync-test.md").writeText("# Sync test\n")
        File(projects, "plan.md").writeText("# Plan\n")
        File(assets, "photo.png").writeBytes(byteArrayOf(1, 2, 3))
        File(obsidian, "workspace.json").writeText("{}")
        File(app.vaultRoot, "Thumbs.db").writeText("ignored")

        val ops = LanFileOps(app, { app.notesEngine }, { true })
        val manifest = ops.manifest()

        assertTrue(manifest.containsKey("FlareIns/notes/sync-test.md"))
        assertTrue(manifest.containsKey("Projects/plan.md"))
        assertTrue(manifest.getValue("Assets/photo.png").binary)
        assertTrue(manifest.containsKey("FlareIns/tasks/inbox.org"))
        assertFalse(manifest.keys.any { it.startsWith(".obsidian/") })
        assertFalse(manifest.containsKey("Thumbs.db"))
    }
}
