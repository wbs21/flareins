package com.rrajath.grove.ui.home

import android.app.Application
import com.flareins.engine.Engine
import com.rrajath.grove.testing.support.MainDispatcherRule
import kotlinx.coroutines.ExperimentalCoroutinesApi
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
class NotesHomeViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val root: File = Files.createTempDirectory("flareins-notes-home").toFile()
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
    fun `refresh keeps cached rows visible and then reflects external deletion`() = runTest {
        engine.createNote("Alpha.md", "# Alpha\n")
        engine.createNote("Beta.md", "# Beta\n")

        val viewModel = NotesHomeViewModel(engine, mainDispatcherRule.appDispatchers)
        advanceUntilIdle()
        assertEquals(2, viewModel.state.value.notes.size)
        assertFalse(viewModel.state.value.loading)

        engine.purgeNote("Beta.md")
        viewModel.refresh()
        // The cached list is still what the screen paints until the background
        // query lands; it must not flip to the empty/loading state.
        assertEquals(2, viewModel.state.value.notes.size)
        assertFalse(viewModel.state.value.loading)

        advanceUntilIdle()
        assertEquals(listOf("Alpha.md"), viewModel.state.value.notes.map { it.path })
    }


    @Test
    fun `loadMore appends the next page without duplicates`() = runTest {
        engine.createNote("Alpha.md", "# Alpha\n")
        engine.createNote("Beta.md", "# Beta\n")
        engine.createNote("Gamma.md", "# Gamma\n")

        val viewModel = NotesHomeViewModel(engine, mainDispatcherRule.appDispatchers, pageSize = 2)
        advanceUntilIdle()
        assertEquals(2, viewModel.state.value.notes.size)
        assertTrue(viewModel.state.value.hasMore)

        viewModel.loadMore()
        advanceUntilIdle()
        val notes = viewModel.state.value.notes
        assertEquals(3, notes.size)
        assertEquals(3, notes.map { it.path }.toSet().size)
        assertFalse(viewModel.state.value.hasMore)
    }
}
