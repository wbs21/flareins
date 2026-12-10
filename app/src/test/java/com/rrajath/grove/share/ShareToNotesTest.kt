package com.rrajath.grove.share

import com.flareins.engine.Engine
import com.rrajath.grove.testing.TestGroveApplication
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.time.LocalDateTime

@RunWith(RobolectricTestRunner::class)
@Config(application = TestGroveApplication::class, sdk = [34])
class ShareToNotesTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun `subject becomes the title`() {
        assertEquals("Reading list", ShareToNotes.titleFor("Reading list", "https://example.com"))
    }

    @Test
    fun `first non-empty line is the fallback title`() {
        assertEquals("A shared thought", ShareToNotes.titleFor(null, "\n\nA shared thought\nbody"))
    }

    @Test
    fun `empty share gets a usable default title`() {
        assertEquals("Shared note", ShareToNotes.titleFor(null, "   "))
    }

    @Test
    fun `sharing creates a Markdown note in the notes vault`() {
        val root = tmp.newFolder("notes")
        val engine = Engine(root, File(tmp.root, "index.sqlite"))
        val now = LocalDateTime.parse("2026-12-01T09:30:15")

        val path = ShareToNotes.save(engine, "Reading list", "https://example.com/article", now)

        assertEquals("2026-12-01-093015-shared.md", path)
        val text = File(root, path).readText()
        assertTrue(text.startsWith("---\ncreated: 2026-12-01\n---\n\n# Reading list\n\n"))
        assertTrue(text.contains("https://example.com/article"))
        engine.close()
    }
}
