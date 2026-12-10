package com.rrajath.grove.notesfeature.ui.notes

import android.app.Application
import com.flareins.engine.Engine
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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

        // Aliases and the frontmatter title must also survive an index rebuild.
        engine.rebuild()

        assertEquals("Project/Alpha.md", resolveNoteLink(engine, "Project/Alpha"))
        assertEquals("Project/Alpha.md", resolveNoteLink(engine, "Alpha"))
        assertEquals("Beta.md", resolveNoteLink(engine, "Beta Title"))
        assertEquals("Beta.md", resolveNoteLink(engine, "B"))
        assertEquals("Beta.md", resolveNoteLink(engine, "Bee|alias"))
        assertEquals("Beta.md", resolveNoteLink(engine, "Beta#Heading"))
    }

    @Test
    fun `ambiguous wiki targets resolve to the shortest path`() {
        engine.createNote("Deep/Nested/Note.md", "# Nested note\n")
        engine.createNote("Short/Note.md", "# Short note\n")
        engine.createNote("Deep/Nested/Child.md", "# Child\n")

        assertEquals(
            "Deep/Nested/Note.md",
            resolveNoteLink(engine, "Note", fromPath = "Deep/Nested/Child.md"),
        )
        assertEquals("Short/Note.md", resolveNoteLink(engine, "Note", fromPath = "Elsewhere.md"))
    }

    @Test
    fun `wiki targets resolve beyond the first query page`() {
        repeat(40) { index ->
            engine.createNote("note-$index.md", "# Note $index\n")
        }

        assertEquals(
            "note-39.md",
            resolveNoteLink(engine, "note-39", pageSize = 10),
        )
    }

    @Test
    fun `daily note opens the same date and creates it once`() {
        val day = java.time.LocalDate.of(2026, 12, 6)
        assertEquals("2026-12-06.md", openOrCreateDailyNote(engine, day))
        val first = engine.vault.read("2026-12-06.md")
        assertTrue(first.contains("# 2026-12-06"))
        assertEquals("2026-12-06.md", openOrCreateDailyNote(engine, day))
        assertEquals(first, engine.vault.read("2026-12-06.md"))
    }

    @Test
    fun `image embeds resolve relative to the note and attachments folder`() {
        engine.createNote("Project/Alpha.md", "# Alpha\n\n![[pic.png]]\n")
        engine.vault.writeBytes(
            java.io.ByteArrayInputStream(byteArrayOf(1, 2, 3)),
            "attachments/pic.png",
        )

        assertEquals("attachments/pic.png", resolveAttachmentPath(engine, "pic.png", "Project/Alpha.md"))
        assertEquals("attachments/pic.png", resolveAttachmentPath(engine, "![[attachments/pic.png]]", "Project/Alpha.md"))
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


    @Test
    fun `rename does not rewrite a same-named note in another folder`() {
        engine.createNote("A/Project.md", "---\ntitle: A Project\n---\n\n# A Project\n")
        engine.createNote("B/Project.md", "---\ntitle: B Project\n---\n\n# B Project\n")
        engine.createNote(
            "links.md",
            "See [[A/Project]] and [[B/Project]] and [[B/Project|alias]].\n",
        )

        val newPath = renameNote(engine, "B/Project.md", "B Renamed")

        assertEquals("B/B Renamed.md", newPath)
        val linked = engine.vault.read("links.md")
        assertTrue("explicit A link must stay", linked.contains("[[A/Project]]"))
        assertTrue(linked.contains("[[B/B Renamed]]"))
        assertTrue(linked.contains("[[B/B Renamed|alias]]"))
    }


    @Test
    fun `rename keeps dollar signs in the title literal`() {
        engine.createNote("Price.md", "---\ntitle: Price\n---\n\n# Price\n\nBody\n")

        val newPath = renameNote(engine, "Price.md", "Price $5")

        assertEquals("Price $5.md", newPath)
        val text = engine.vault.read(newPath)
        assertTrue(text.contains("# Price $5"))
        assertTrue(text.contains("title: Price $5"))
    }


    @Test
    fun `case-only rename does not add a numeric suffix`() {
        engine.createNote("Note.md", "---\ntitle: Note\n---\n\n# Note\n")

        val newPath = renameNote(engine, "Note.md", "note")

        assertEquals("note.md", newPath)
        assertTrue(engine.vault.exists("note.md"))
        assertTrue(engine.vault.read("note.md").contains("# note"))
    }


    @Test
    fun `rename leaves same-named attachment embeds alone`() {
        engine.createNote("image.md", "---\ntitle: image\n---\n\n# image\n")
        engine.vault.writeBytes(
            java.io.ByteArrayInputStream(byteArrayOf(1, 2, 3)),
            "attachments/image.png",
        )
        engine.createNote("embed.md", "![[image.png]]\n")

        renameNote(engine, "image.md", "Picture")

        assertEquals("![[image.png]]", engine.vault.read("embed.md").trim())
    }


    @Test
    fun `deleting a note can keep or remove its imported attachments`() {
        engine.createNote("Keep.md", "# Keep\n")
        engine.importAsset(
            input = java.io.ByteArrayInputStream(byteArrayOf(1)),
            path = "attachments/keep.png",
            name = "keep.png",
            linkedFrom = "Keep.md",
        )
        deleteNote(engine, "Keep.md", deleteAttachments = false)
        assertFalse(engine.vault.exists("Keep.md"))
        assertTrue(engine.vault.exists("attachments/keep.png"))

        engine.createNote("Drop.md", "# Drop\n")
        engine.importAsset(
            input = java.io.ByteArrayInputStream(byteArrayOf(2)),
            path = "attachments/drop.png",
            name = "drop.png",
            linkedFrom = "Drop.md",
        )
        deleteNote(engine, "Drop.md", deleteAttachments = true)
        assertFalse(engine.vault.exists("Drop.md"))
        assertFalse(engine.vault.exists("attachments/drop.png"))
    }

    @Test
    fun `deleting a note keeps attachments another note still references`() {
        engine.createNote("Author.md", "# Author\n")
        engine.importAsset(
            input = java.io.ByteArrayInputStream(byteArrayOf(3)),
            path = "attachments/shared.png",
            name = "shared.png",
            linkedFrom = "Author.md",
        )
        engine.importAsset(
            input = java.io.ByteArrayInputStream(byteArrayOf(4)),
            path = "attachments/markdown.png",
            name = "markdown.png",
            linkedFrom = "Author.md",
        )
        engine.createNote(
            "Referrer.md",
            "# Referrer\n\n![[attachments/shared.png]]\n\n![](attachments/markdown.png)\n",
        )

        deleteNote(engine, "Author.md", deleteAttachments = true)

        assertFalse(engine.vault.exists("Author.md"))
        assertTrue(engine.vault.exists("attachments/shared.png"))
        assertTrue(engine.vault.exists("attachments/markdown.png"))
    }

    @Test
    fun `wiki target keys ignore alias heading block and extension`() {
        assertEquals("note", wikiTargetKey("Note"))
        assertEquals("note", wikiTargetKey("Note.md"))
        assertEquals("note", wikiTargetKey("Note#Heading"))
        assertEquals("note", wikiTargetKey("Note|Alias"))
        assertEquals("note", wikiTargetKey("Note^block"))
        assertEquals("folder/note", wikiTargetKey("./Folder/Note.md"))
    }

    @Test
    fun `missing wiki links create a note beside the source`() {
        engine.createNote("Folder/Source.md", "# Source\n")

        assertEquals(
            "Folder/New Note.md",
            createLinkedNote(engine, "New Note#Heading", fromPath = "Folder/Source.md"),
        )
        assertTrue(engine.vault.exists("Folder/New Note.md"))
        assertEquals("# New Note", engine.vault.read("Folder/New Note.md").trim())

        assertEquals(
            "Elsewhere/Path.md",
            createLinkedNote(engine, "./Elsewhere/Path.md", fromPath = "Folder/Source.md"),
        )
        assertTrue(engine.vault.exists("Elsewhere/Path.md"))
    }

    @Test
    fun `missing wiki links never overwrite or escape the vault`() {
        engine.createNote("Folder/Source.md", "# Source\n")
        engine.createNote("Folder/Existing.md", "original\n")

        assertEquals(
            "Folder/Existing.md",
            createLinkedNote(engine, "Existing", fromPath = "Folder/Source.md"),
        )
        assertEquals("original\n", engine.vault.read("Folder/Existing.md"))

        assertNull(linkedNotePath("../Escape", fromPath = "Folder/Source.md"))
        assertNull(linkedNotePath("/Absolute", fromPath = "Folder/Source.md"))
        assertNull(linkedNotePath("picture.png", fromPath = "Folder/Source.md"))
        assertNull(createLinkedNote(engine, "../Escape", fromPath = "Folder/Source.md"))
    }

    @Test
    fun `notes created in the same minute get unique paths`() {
        val now = java.time.LocalDateTime.of(2026, 12, 8, 10, 30)
        val first = createNote(engine, now)
        val second = createNote(engine, now)

        assertEquals("2026-12-08-1030.md", first)
        assertEquals("2026-12-08-1030-2.md", second)
        assertTrue(engine.vault.exists(first))
        assertTrue(engine.vault.exists(second))
    }
}
