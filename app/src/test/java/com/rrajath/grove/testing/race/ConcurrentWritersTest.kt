package com.rrajath.grove.testing.race

import com.rrajath.grove.taskeditor.ui.editor.*

import com.rrajath.grove.ui.RoomTaskEditorIndex
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.rrajath.grove.GroveApplication
import com.rrajath.grove.taskeditor.R as TaskEditorR
import com.rrajath.grove.coreorg.clock.ClockId
import com.rrajath.grove.coreorg.clock.ClockResult
import com.rrajath.grove.coredata.data.GroveDatabase
import com.rrajath.grove.coredata.data.ReminderEntity
import com.rrajath.grove.coreorg.org.OrgKeywords
import com.rrajath.grove.coreorg.org.OrgParser
import com.rrajath.grove.reminders.completeReminderInFile
import com.rrajath.grove.coremodel.settings.GroveSettings
import com.rrajath.grove.settings.SettingsRepository
import com.rrajath.grove.testing.FakeFileStore
import com.rrajath.grove.testing.FakeSettingsRepository
import com.rrajath.grove.testing.FakeSyncTrigger
import com.rrajath.grove.testing.InMemoryGroveDatabase
import com.rrajath.grove.testing.TestClockService
import com.rrajath.grove.testing.TestGroveApplication
import com.rrajath.grove.testing.TestVaultSeeder
import com.rrajath.grove.testing.support.GatedFileStore
import com.rrajath.grove.testing.support.IsolatedPreferencesDataStore
import com.rrajath.grove.testing.support.MainDispatcherRule
import com.rrajath.grove.testing.support.raceWrites
import com.rrajath.grove.taskeditor.ui.editor.EditorViewModel
import com.rrajath.grove.coremodel.ui.util.UiText
import com.rrajath.grove.taskeditor.ui.vault.DocumentUiState
import com.rrajath.grove.taskeditor.ui.vault.DocumentViewModel
import com.rrajath.grove.taskeditor.ui.vault.*
import com.rrajath.grove.taskeditor.ui.vault.NoteRef
import com.rrajath.grove.coreorg.vault.Vault
import com.rrajath.grove.ui.markLedgerRowDone
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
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
import com.rrajath.grove.clock.asTaskEditorClock
import java.time.LocalDateTime

/**
 * M3 race tests: two real in-app writers on one file, interleaved
 * deterministically by [raceWrites] (the first writer is held mid-save while
 * the second runs). Each pair runs in both orders, so every writer is once the
 * one that arrives while the other holds the vault lock. Every test fails when
 * the arriving writer skips [Vault.withWriteLock] or reads outside it: it then
 * builds on the pre-race text and one of the two changes is silently lost.
 *
 * Pairs (from the testing plan): editor save vs reminder Complete, Ledger
 * widget mark-done vs an Outline edit.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = TestGroveApplication::class, sdk = [34])
class ConcurrentWritersTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val app = ApplicationProvider.getApplicationContext<GroveApplication>()
    private val keywords = OrgKeywords.DEFAULT

    private val fake = FakeFileStore(
        mapOf(
            "work.org" to "* TODO Alpha\nAlpha body.\n* TODO Beta\nSCHEDULED: <2026-12-01 Tue 09:00>\n",
        ),
    )
    private val store = GatedFileStore(fake)
    private val vault = Vault(store, keywords, parseDispatcher = mainDispatcherRule.dispatcher)
    private val vaultFlow = MutableStateFlow<Vault?>(vault)
    private val sync = FakeSyncTrigger()
    private val settings = FakeSettingsRepository(GroveSettings(vaultTreeUri = "content://vault/tree"))
    private val db: GroveDatabase = InMemoryGroveDatabase.create(queryCoroutineContext = mainDispatcherRule.dispatcher)
    private val scope = CoroutineScope(mainDispatcherRule.dispatcher)
    private var now = LocalDateTime.parse("2026-12-01T09:00")
    private val clockService = TestClockService.create(vaultFlow, db, store, settings, scope, keywords, now = { now })

    private val settingsStore = IsolatedPreferencesDataStore()
    private val settingsRepository = SettingsRepository(app, scope, settingsStore.store)
    private val liveVms = mutableListOf<androidx.lifecycle.ViewModel>()

    @After
    fun tearDown() {
        liveVms.forEach { it.viewModelScope.cancel() }
        scope.cancel()
        db.close()
        settingsStore.close()
    }

    private suspend fun disk(file: String = "work.org") = fake.read(file)

    private fun lineOf(text: String, title: String) = OrgParser.parse(text, keywords).headlines.first { it.title == title }.lineIndex

    private fun editor() = EditorViewModel(
        vaultFlow = vaultFlow,
        sync = sync,
        index = RoomTaskEditorIndex(db),
        settings = settings,
        keywords = MutableStateFlow(keywords),
        dispatchers = mainDispatcherRule.appDispatchers,
    ).also { liveVms += it }

    private suspend fun outline(): DocumentViewModel {
        settingsRepository.settings.first()
        return DocumentViewModel(
            vaultFlow = vaultFlow,
            keywordsFlow = MutableStateFlow(keywords),
            sync = sync,
            index = RoomTaskEditorIndex(db),
            settings = settingsRepository,
            dispatchers = mainDispatcherRule.appDispatchers,
            app = app,
            clock = clockService.asTaskEditorClock(),
            fileIndexed = MutableSharedFlow(extraBufferCapacity = 8),
        ).also { liveVms += it }
    }

    private val betaReminder = ReminderEntity(
        key = "work.org|Beta",
        fileName = "work.org",
        headingPath = "Beta",
        headingTitle = "Beta",
        headingLevel = 1,
        planningType = "SCHEDULED",
        triggerAtMillis = 0,
        notificationId = 1,
        isTask = true,
    )

    private suspend fun completeBeta() {
        completeReminderInFile(vault, betaReminder, keywords.done.first(), settings, now)
    }

    // ---- Editor save vs reminder Complete -------------------------------------

    @Test
    fun `a reminder Complete that arrives during an editor save lands after it`() = runTest {
        val vm = editor()
        vm.load(NoteRef("work.org", 0))
        advanceUntilIdle()
        vm.onBufferChange(vm.state.value.buffer.trimEnd() + "\nMore alpha.\n")

        raceWrites(store, "work.org", first = { vm.save() }, second = { completeBeta() })

        val text = disk()
        assertTrue("editor edit lost:\n$text", text.contains("Alpha body.\nMore alpha.\n"))
        assertTrue("reminder Complete lost:\n$text", text.contains("* DONE Beta"))
    }

    @Test
    fun `an editor save that arrives during a reminder Complete asks to reload, and Force Save keeps both`() = runTest {
        val vm = editor()
        vm.load(NoteRef("work.org", 0))
        advanceUntilIdle()
        vm.onBufferChange(vm.state.value.buffer.trimEnd() + "\nMore alpha.\n")

        raceWrites(store, "work.org", first = { completeBeta() }, second = { vm.save() })

        assertTrue("the editor saved over a write it never saw", vm.state.value.staleFile)
        assertTrue(vm.state.value.dirty)
        assertTrue(disk().contains("* DONE Beta"))

        vm.save(force = true)
        advanceUntilIdle()
        val text = disk()
        assertTrue("editor edit lost:\n$text", text.contains("Alpha body.\nMore alpha.\n"))
        assertTrue("reminder Complete lost:\n$text", text.contains("* DONE Beta"))
    }

    // ---- Ledger widget mark-done vs Outline edit ---------------------------------

    private suspend fun ledgerDoneAlpha() {
        markLedgerRowDone(vault, "work.org", lineOf(disk(), "Alpha"), "Alpha", null, null, settings, now)
    }

    private fun loaded(vm: DocumentViewModel) = vm.state.value as DocumentUiState.Loaded

    @Test
    fun `a widget mark-done that arrives during an Outline edit lands after it`() = runTest {
        val vm = outline()
        vm.load("work.org")
        advanceUntilIdle()
        val beta = loaded(vm).document.headlines.first { it.title == "Beta" }

        raceWrites(store, "work.org", first = { vm.setPriority(beta, 'A') }, second = { ledgerDoneAlpha() })

        val text = disk()
        assertTrue("Outline edit lost:\n$text", text.contains("* TODO [#A] Beta"))
        assertTrue("widget mark-done lost:\n$text", text.contains("* DONE Alpha"))
    }

    @Test
    fun `an Outline edit that arrives during a widget mark-done is dropped with a toast, not saved over it`() = runTest {
        val vm = outline()
        vm.load("work.org")
        advanceUntilIdle()
        val beta = loaded(vm).document.headlines.first { it.title == "Beta" }
        // The toast clears itself after a delay, which advanceUntilIdle skips past.
        val toasts = mutableListOf<UiText>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            vm.toast.filterNotNull().collect { toasts += it.message }
        }

        raceWrites(store, "work.org", first = { ledgerDoneAlpha() }, second = { vm.setPriority(beta, 'A') })

        val text = disk()
        assertTrue("widget mark-done lost:\n$text", text.contains("* DONE Alpha"))
        assertFalse("the edit was applied to a document it never saw:\n$text", text.contains("[#A]"))
        assertEquals(listOf(UiText.res(TaskEditorR.string.outline_edit_stale)), toasts)
        assertEquals("the screen shows the disk version", text, loaded(vm).document.text)
    }
}
