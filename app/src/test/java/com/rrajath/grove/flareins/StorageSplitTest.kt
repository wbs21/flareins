package com.rrajath.grove.flareins

import com.rrajath.grove.vault.JvmFileStore
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import java.nio.file.Files

/**
 * FlareIns' core storage boundary: the task vault is rooted at `tasks/`, the
 * Markdown engine at `notes/`. Neither store can see the other's files, even
 * though both live under the same vault root.
 */
class StorageSplitTest {

    @Test
    fun `task store lists only org files under tasks`() {
        runBlocking {
            val root = Files.createTempDirectory("flareins-split").toFile()
            val tasks = root.resolve("tasks").apply { mkdirs() }
            val notes = root.resolve("notes").apply { mkdirs() }
            tasks.resolve("inbox.org").writeText("* TODO buy milk\n")
            tasks.resolve("projects").apply { mkdirs() }.resolve("acme.org")
                .writeText("* TODO ship it\n")
            notes.resolve("idea.md").writeText("# Idea\n\nA markdown note.\n")

            val taskStore = JvmFileStore(tasks)
            val noteStore = JvmFileStore(notes)

            assertEquals(
                listOf("inbox.org", "projects/acme.org"),
                taskStore.list().map { it.name }.sorted(),
            )
            assertEquals(listOf("idea.md"), noteStore.list().map { it.name })

            root.deleteRecursively()
        }
    }
}
