package com.rrajath.grove.ui.notes

import android.app.Application
import com.flareins.engine.Engine
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.nio.file.Files

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class NotesFilesTest {
    private val root: File = Files.createTempDirectory("flareins-notes-files").toFile()
    private val engine = Engine(
        vaultRoot = File(root, "notes"),
        indexFile = File(root, "index/index.sqlite"),
    )

    @After
    fun tearDown() {
        engine.close()
        root.deleteRecursively()
    }

    @Test
    fun `wiki targets resolve by path, file name, title and alias`() {
        engine.createNote(
            "Project/Alpha.md",
            "---\ntitle: Alpha\n---\n\n# Alpha\n",
        )
        engine.createNote(
            "Beta.md",
            "---\ntitle: Beta Title\naliases: [B, Bee]\n---\n\n# Beta\n",
        )

        assertEquals("Project/Alpha.md", resolveNoteLink(engine, "Project/Alpha"))
        assertEquals("Project/Alpha.md", resolveNoteLink(engine, "Alpha"))
        assertEquals("Beta.md", resolveNoteLink(engine, "Beta Title"))
        assertEquals("Beta.md", resolveNoteLink(engine, "B"))
        assertEquals("Beta.md", resolveNoteLink(engine, "Bee|alias"))
        assertEquals("Beta.md", resolveNoteLink(engine, "Beta#Heading"))
    }

    @Test
    fun `rename updates the file name, title and every wiki reference`() {
        engine.createNote(
            "Project/Alpha.md",
            "---\ntitle: Alpha\n---\n\n# Alpha\n\nBody\n",
        )
        engine.createNote(
            "link.md",
            "---\ntitle: Link\n---\n\nSee [[Alpha]] and [[Alpha|alias]] and [[Alpha#Heading]].\n",
        )

        val newPath = renameNote(engine, "Project/Alpha.md", "Renamed")

        assertEquals("Project/Renamed.md", newPath)
        assertTrue(engine.vault.exists("Project/Renamed.md"))
        assertFalse(engine.vault.exists("Project/Alpha.md"))
        val renamed = engine.vault.read("Project/Renamed.md")
        assertTrue(renamed.contains("title: Renamed"))
        assertTrue(renamed.contains("# Renamed"))

        val linked = engine.vault.read("link.md")
        assertTrue(linked.contains("[[Renamed]]"))
        assertTrue(linked.contains("[[Renamed|alias]]"))
        assertTrue(linked.contains("[[Renamed#Heading]]"))
        assertFalse(linked.contains("[[Alpha"))
    }
}
