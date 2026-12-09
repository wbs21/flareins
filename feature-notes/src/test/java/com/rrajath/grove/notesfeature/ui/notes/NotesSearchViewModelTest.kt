package com.rrajath.grove.notesfeature.ui.notes

import android.app.Application
import com.flareins.engine.Engine
import com.rrajath.grove.notesfeature.testing.MainDispatcherRule
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.nio.file.Files

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class NotesSearchViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val root: File = Files.createTempDirectory("flareins-notes-search").toFile()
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
    fun `query and selected tags survive refreshes and AND together`() = runTest {
        engine.createNote(
            "Alpha.md",
            "---\ntitle: Alpha\n---\n\n# Alpha\n\nA project note. #work",
        )
        engine.createNote(
            "Beta.md",
            "---\ntitle: Beta\n---\n\n# Beta\n\nA personal note. #home",
        )

        val viewModel = NotesSearchViewModel(engine, mainDispatcherRule.appDispatchers)
        advanceUntilIdle()
        assertEquals(setOf("Alpha.md", "Beta.md"), viewModel.state.value.results.map { it.path }.toSet())

        viewModel.onQueryChange("Alpha")
        advanceUntilIdle()
        assertEquals(listOf("Alpha.md"), viewModel.state.value.results.map { it.path })

        viewModel.toggleTag("work")
        advanceUntilIdle()
        assertEquals(listOf("Alpha.md"), viewModel.state.value.results.map { it.path })

        viewModel.toggleTag("home")
        advanceUntilIdle()
        assertTrue(viewModel.state.value.results.isEmpty())

        // State is owned by the ViewModel, so returning from a note keeps both
        // the query and tags; clearing tags re-runs the same query.
        assertEquals("Alpha", viewModel.state.value.query)
        assertEquals(setOf("work", "home"), viewModel.state.value.selectedTags)
        viewModel.clearTags()
        advanceUntilIdle()
        assertEquals(listOf("Alpha.md"), viewModel.state.value.results.map { it.path })
    }


    @Test
    fun `search results can reveal more than one page`() = runTest {
        engine.createNote("Alpha.md", "# Alpha\n")
        engine.createNote("Beta.md", "# Beta\n")

        val viewModel = NotesSearchViewModel(
            engine,
            mainDispatcherRule.appDispatchers,
            pageSize = 1,
        )
        advanceUntilIdle()
        assertEquals(1, viewModel.state.value.results.size)
        assertEquals(true, viewModel.state.value.hasMore)

        viewModel.showMore()
        assertEquals(2, viewModel.state.value.results.size)
        assertEquals(false, viewModel.state.value.hasMore)
    }

    @Test
    fun `search failure offers a retry and recovers`() = runTest {
        engine.createNote("Alpha.md", "# Alpha\n")

        var fail = true
        val viewModel = NotesSearchViewModel(
            engine,
            mainDispatcherRule.appDispatchers,
            queryNotes = { query ->
                if (fail) error("index unavailable")
                engine.queryNotes(query)
            },
        )
        advanceUntilIdle()
        assertTrue(viewModel.state.value.failed)
        assertFalse(viewModel.state.value.loading)
        assertTrue(viewModel.state.value.results.isEmpty())

        fail = false
        viewModel.retry()
        advanceUntilIdle()

        assertFalse(viewModel.state.value.failed)
        assertEquals(listOf("Alpha.md"), viewModel.state.value.results.map { it.path })
    }

    @Test
    fun `tag browsing pages through more than sixty notes`() = runTest {
        repeat(70) { index ->
            engine.createNote("bulk-$index.md", "# Bulk $index\n\n#bulk\n")
        }

        val viewModel = NotesSearchViewModel(engine, mainDispatcherRule.appDispatchers)
        advanceUntilIdle()
        viewModel.toggleTag("bulk")
        advanceUntilIdle()

        assertEquals(60, viewModel.state.value.results.size)
        assertTrue(viewModel.state.value.hasMore)

        viewModel.showMore()
        assertEquals(70, viewModel.state.value.results.size)
        assertEquals(false, viewModel.state.value.hasMore)
    }

    @Test
    fun `engine changes refresh the search cache`() = runTest {
        engine.createNote("Alpha.md", "# Alpha\n")
        val viewModel = NotesSearchViewModel(engine, mainDispatcherRule.appDispatchers)
        advanceUntilIdle()
        assertEquals(1, viewModel.state.value.results.size)

        engine.createNote("Beta.md", "# Beta\n")
        advanceTimeBy(1_100)
        advanceUntilIdle()

        assertTrue(viewModel.state.value.results.any { it.path == "Beta.md" })
    }

    @Test
    fun `pull refresh picks up an externally written note`() = runTest {
        engine.createNote("Alpha.md", "# Alpha\n")
        val viewModel = NotesSearchViewModel(engine, mainDispatcherRule.appDispatchers)
        advanceUntilIdle()
        assertEquals(1, viewModel.state.value.results.size)

        // Bypass the engine (as a sync or external writer would).
        engine.vault.write("# External\n", "external.md")
        viewModel.pullRefresh()
        advanceUntilIdle()

        assertTrue(viewModel.state.value.results.any { it.path == "external.md" })
    }
}
