package com.rrajath.grove.ui

import androidx.annotation.StringRes
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.CreationExtras
import com.rrajath.grove.coremodel.AppDispatchers
import com.rrajath.grove.GroveApplication
import com.rrajath.grove.R
import com.rrajath.grove.capturefeature.capture.ShareIntake
import com.rrajath.grove.coremodel.clock.ClockResult
import com.rrajath.grove.clock.ClockService
import com.rrajath.grove.coremodel.clock.FileWrite
import com.rrajath.grove.coremodel.clock.RunningClock
import com.rrajath.grove.taskeditor.ui.clock.ClockAction
import com.rrajath.grove.taskeditor.ui.clock.ClockActions
import com.rrajath.grove.coreui.ui.components.clock.LiveClock
import com.rrajath.grove.coremodel.ui.util.UiText
import com.rrajath.grove.coreui.ui.vault.OutlineSnack
import com.rrajath.grove.capturefeature.capture.SharedPayload
import com.rrajath.grove.coredata.data.FavoriteNote
import com.rrajath.grove.data.FavoritesRepository
import com.rrajath.grove.coredata.data.GroveDatabase
import com.rrajath.grove.coreorg.org.NotePlacement
import com.rrajath.grove.coreorg.org.OrgParser
import com.rrajath.grove.coreorg.org.OrgTimestamp
import com.rrajath.grove.reminders.AlarmScheduler
import com.rrajath.grove.reminders.ExactAlarmPrompt
import com.rrajath.grove.search.SavedSearch
import com.rrajath.grove.search.SearchRepository
import com.rrajath.grove.coremodel.settings.AgendaSwipeAction
import com.rrajath.grove.coremodel.settings.ClockCardPlacement
import com.rrajath.grove.coremodel.settings.FontSizePreference
import com.rrajath.grove.coremodel.settings.GroveSettings
import com.rrajath.grove.coremodel.settings.DateLocalePreference
import com.rrajath.grove.coremodel.settings.WeekStart
import com.rrajath.grove.coremodel.settings.NoteOpenMode
import com.rrajath.grove.coremodel.settings.NotebookDisplayNameMode
import com.rrajath.grove.coremodel.settings.OutlineToggle
import com.rrajath.grove.coremodel.settings.ReminderLeadTime
import com.rrajath.grove.settings.SettingsRepository
import com.rrajath.grove.settings.SettingsSerialization
import com.rrajath.grove.settings.BackupSection
import com.rrajath.grove.settings.sections
import com.rrajath.grove.coremodel.settings.SyncMode
import com.rrajath.grove.coremodel.settings.ThemeMode
import com.rrajath.grove.coremodel.settings.ThemePreference
import com.rrajath.grove.coremodel.sync.SyncTrigger
import com.rrajath.grove.coreui.ui.newbadge.NewBadgeState
import com.rrajath.grove.orgeditorui.ui.editor.LinkSearchItem
import com.rrajath.grove.ui.vault.NotebookItem
import com.rrajath.grove.orgeditorui.ui.vault.RefileNotebook
import com.rrajath.grove.orgeditorui.ui.vault.RefileUiState
import com.rrajath.grove.ui.vault.allFolderDirs
import com.rrajath.grove.orgeditorui.ui.vault.loadRefileSearchIndex
import com.rrajath.grove.orgeditorui.ui.vault.withSearchHit
import com.rrajath.grove.orgeditorui.ui.vault.headlineAtLine
import com.rrajath.grove.coreorg.vault.Vault
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate
import kotlinx.coroutines.withContext
import com.rrajath.grove.taskeditor.ui.vault.NoteRef


/** One task heading the host should open after a create action. */
data class CreatedTask(
    val ref: NoteRef,
    val isNew: Boolean,
    /** New task: put the caret at the heading title, not the empty body. */
    val titleFirst: Boolean = false,
)

class AppViewModel(
    private val settingsRepository: SettingsRepository,
    private val searchRepository: SearchRepository,
    private val favoritesRepository: FavoritesRepository,
    private val database: GroveDatabase,
    private val sync: SyncTrigger,
    private val vaultFlow: StateFlow<Vault?>,
    private val pendingShare: MutableStateFlow<SharedPayload?>,
    private val dispatchers: AppDispatchers,
    // Kept for the handful of Android Context APIs with no JVM stub: Toast,
    // asset streams, contentResolver, and getString.
    private val app: GroveApplication,
    private val clockService: ClockService,
    private val templatesRepository: com.rrajath.grove.capturefeature.capture.TemplatesRepository = app.templatesRepository,
    // The vault's store, for the attachment folder move offer; injectable for tests.
    private val attachStore: () -> com.rrajath.grove.coreorg.vault.FileStore? = { app.fileStore.value },
    // What consumeSharedContent routes a share through; tests swap the ID, title and toast hooks.
    private val shareIntake: ShareIntake.Deps = ShareIntake.Deps(
        settings = settingsRepository,
        vault = vaultFlow,
        sync = sync,
        context = app,
        newOrgId = { app.orgIdAllocator.next() },
        fetchTitle = { url -> com.rrajath.grove.capturefeature.capture.PageTitleFetcher.fetch(url, app) },
        notify = ShareIntake.toaster(app),
    ),
) : ViewModel() {

    /** Open clocks, newest first: the sidebar card and the Notebooks banner show the first. */
    val runningClocks: StateFlow<List<RunningClock>> get() = clockService.running

    /**
     * The running clock with its heading's closed mode-line total, read from its
     * file each time the running clock changes, so the sidebar card and the
     * Notebooks banner can show `0:25:13 · 1:40`.
     */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val liveClock: StateFlow<LiveClock?> = combine(
        clockService.running.map { it.firstOrNull() }.distinctUntilChanged(),
        vaultFlow,
    ) { clock, vault -> clock to vault }
        .distinctUntilChanged()
        .mapLatest { (clock, vault) ->
            clock?.let {
                val doc = withContext(dispatchers.io) {
                    runCatching { vault?.open(it.fileName) }.getOrNull()
                }
                LiveClock(it, ClockActions.runningClosedMinutes(doc, it.start))
            }
        }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private var clockSnackId = 0L
    private val _clockSnack = MutableStateFlow<OutlineSnack?>(null)

    /** The sidebar card's and Notebooks banner's Clock out / Cancel message, with Undo. */
    val clockSnack: StateFlow<OutlineSnack?> = _clockSnack

    // What the shown clockSnack's Undo puts back.
    private var clockUndo: List<FileWrite> = emptyList()

    /** Clock out [clock] (sidebar card, Notebooks banner), then offer Undo. */
    fun clockOut(clock: RunningClock) = viewModelScope.launch {
        val result = clockService.clockOut(clock)
        val minutes = (result as? ClockResult.Done)?.writes
            ?.firstOrNull { it.fileName == clock.fileName }
            ?.let { ClockActions.loggedMinutes(it.doc, clock.start) }
        clockDone(ClockAction.OUT, result, minutes)
    }

    /** Cancel [clock] without logging it (sidebar card, Notebooks banner), then offer Undo. */
    fun cancelClock(clock: RunningClock) = viewModelScope.launch {
        clockDone(ClockAction.CANCEL, clockService.cancel(clock), null)
    }

    private fun clockDone(action: ClockAction, result: ClockResult, minutes: Int?) {
        clockUndo = (result as? ClockResult.Done)?.writes.orEmpty()
        ClockActions.message(action, result, minutes)?.let { showClockSnack(it, undoable = result is ClockResult.Done) }
    }

    /**
     * Put back the files the last clock out or cancel wrote, unless one changed
     * since (a sync, another edit): then nothing is written and the snack says so.
     */
    fun undoClock() {
        val writes = clockUndo
        clockUndo = emptyList()
        _clockSnack.value = null
        if (writes.isEmpty()) return
        viewModelScope.launch {
            val vault = vaultFlow.value ?: return@launch
            val restored = vault.withWriteLock {
                if (writes.any { vault.revision(it.fileName) != it.revisionAfter }) return@withWriteLock false
                writes.forEach {
                    vault.save(it.fileName, it.before)
                    sync.requestReindex(it.fileName, it.before, "clock undo")
                }
                true
            }
            if (!restored) ClockActions.message(ClockAction.OUT, ClockResult.NotFound)?.let { showClockSnack(it, undoable = false) }
        }
    }

    private fun showClockSnack(message: UiText, undoable: Boolean = true) {
        val snack = OutlineSnack(message, ++clockSnackId, undoable)
        _clockSnack.value = snack
        viewModelScope.launch {
            delay(4200)
            if (_clockSnack.value?.id == snack.id) {
                _clockSnack.value = null
                clockUndo = emptyList()
            }
        }
    }

    fun setClockOutWhenDone(enabled: Boolean) =
        viewModelScope.launch { settingsRepository.setClockOutWhenDone(enabled) }

    fun setDiscardZeroClocks(enabled: Boolean) =
        viewModelScope.launch { settingsRepository.setDiscardZeroClocks(enabled) }

    fun setClockNotification(enabled: Boolean) =
        viewModelScope.launch { settingsRepository.setClockNotification(enabled) }

    fun setClockInState(keyword: String?) =
        viewModelScope.launch { settingsRepository.setClockInState(keyword) }

    fun setClockOutState(keyword: String?) =
        viewModelScope.launch { settingsRepository.setClockOutState(keyword) }

    fun setClockCardPlacement(placement: ClockCardPlacement) =
        viewModelScope.launch { settingsRepository.setClockCardPlacement(placement) }

    /** Null until the DataStore emits, so the UI can gate on first load. */
    val settings: StateFlow<GroveSettings?> = settingsRepository.settings
        .map { it as GroveSettings? }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** Existing vault directories, for the Dailies location field. */
    val directories: StateFlow<List<String>> = database.indexDao().notebooksFlow()
        .map { list -> allFolderDirs(list.map { NotebookItem(it.fileName, 0, 0, false) }).sorted() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val savedSearches: StateFlow<List<SavedSearch>> = searchRepository.savedSearches
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun deleteSavedSearch(id: String) =
        viewModelScope.launch { searchRepository.deleteSearch(id) }

    fun renameSavedSearch(id: String, name: String) =
        viewModelScope.launch { searchRepository.renameSearch(id, name) }

    val favorites: StateFlow<List<FavoriteNote>> = favoritesRepository.favorites
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    init {
        // In-app renames/moves re-key favorites directly (NotebooksViewModel). This catches the
        // rest: a file renamed or moved outside the app (Emacs, then Syncthing) only shows up as
        // an index change, so whenever the indexed file set changes, re-point any favorite whose
        // file is gone at wherever its heading's stable id now lives. Also re-run when the
        // favorites themselves change: a backup import can bring favorites whose paths
        // come from another device's vault. Terminates: relocateMissing writes only when it
        // heals something, and a second pass over healed favorites changes nothing.
        viewModelScope.launch {
            combine(
                database.indexDao().notebooksFlow()
                    .map { list -> list.mapTo(HashSet()) { it.fileName } }
                    .distinctUntilChanged(),
                favoritesRepository.favorites.distinctUntilChanged(),
            ) { files, _ -> files }
                .collect { files ->
                    if (files.isEmpty()) return@collect
                    val dao = database.indexDao()
                    runCatching {
                        favoritesRepository.relocateMissing(files) { id ->
                            dao.noteLocationByOrgId(id) ?: dao.noteLocationByCustomId(id)
                        }
                    }
                }
        }
    }

    /**
     * Set right after the quick-add composer writes a task, so the host can open
     * that heading's editor. Consumed once by the navigation layer.
     */
    private val _quickAddCreated = MutableStateFlow<CreatedTask?>(null)
    val quickAddCreated: StateFlow<CreatedTask?> = _quickAddCreated

    fun consumeQuickAddCreated() {
        _quickAddCreated.value = null
    }

    private val _clockNotificationsOff = MutableStateFlow(false)

    /** The one-time "Clock notifications are off" snackbar (see `ClockPermissionPrompt`) is up. */
    val clockNotificationsOff: StateFlow<Boolean> = _clockNotificationsOff

    fun showClockNotificationsOff() {
        _clockNotificationsOff.value = true
        viewModelScope.launch {
            delay(6000)
            _clockNotificationsOff.value = false
        }
    }

    fun dismissClockNotificationsOff() {
        _clockNotificationsOff.value = false
    }

    /**
     * @param customId the heading's existing or newly-written stable id — see
     *   [com.rrajath.grove.taskeditor.ui.vault.DocumentViewModel.ensureStableId], which the caller
     *   (the currently-open [com.rrajath.grove.taskeditor.ui.vault.DocumentViewModel]) must resolve
     *   first so this favorite can be found again by id instead of by raw line number
     *   (line numbers drift under external edits, which is this app's primary edit path).
     */
    fun addFavorite(fileName: String, lineIndex: Int, title: String, customId: String?) =
        viewModelScope.launch {
            favoritesRepository.addFavorite(FavoriteNote(fileName, lineIndex, title, customId))
        }

    fun removeFavorite(fileName: String, lineIndex: Int, customId: String? = null) =
        viewModelScope.launch { favoritesRepository.removeFavorite(fileName, lineIndex, customId) }

    fun renameFavorite(fileName: String, lineIndex: Int, title: String, customId: String? = null) =
        viewModelScope.launch { favoritesRepository.renameFavorite(fileName, lineIndex, title, customId) }

    fun moveFavorite(fileName: String, lineIndex: Int, delta: Int, customId: String? = null) =
        viewModelScope.launch { favoritesRepository.moveFavorite(fileName, lineIndex, delta, customId) }

    fun setThemeMode(mode: ThemeMode) =
        viewModelScope.launch { settingsRepository.updateThemeSelection { it.copy(mode = mode) } }

    fun setLightTheme(theme: ThemePreference) =
        viewModelScope.launch { settingsRepository.updateThemeSelection { it.copy(light = theme) } }

    fun setDarkTheme(theme: ThemePreference) =
        viewModelScope.launch { settingsRepository.updateThemeSelection { it.copy(dark = theme) } }

    fun setSyncAppIconWithTheme(enabled: Boolean) = viewModelScope.launch {
        settingsRepository.setSyncAppIconWithTheme(enabled)
        if (enabled) toast(R.string.settings_app_icon_restart)
    }

    fun setAppFontSize(fontSize: FontSizePreference) =
        viewModelScope.launch { settingsRepository.setAppFontSize(fontSize) }

    fun setReadModeFontSize(fontSize: FontSizePreference) =
        viewModelScope.launch { settingsRepository.setReadModeFontSize(fontSize) }

    fun setEditModeFontSize(fontSize: FontSizePreference) =
        viewModelScope.launch { settingsRepository.setEditModeFontSize(fontSize) }

    fun setDefaultNoteOpenMode(mode: NoteOpenMode) =
        viewModelScope.launch { settingsRepository.setDefaultNoteOpenMode(mode) }

    fun setNewNoteCursor(cursor: com.rrajath.grove.coremodel.settings.NewNoteCursor) =
        viewModelScope.launch { settingsRepository.setNewNoteCursor(cursor) }

    fun setAutoSaveNotes(enabled: Boolean) =
        viewModelScope.launch { settingsRepository.setAutoSaveNotes(enabled) }

    fun setCapitalizeHeadings(enabled: Boolean) =
        viewModelScope.launch { settingsRepository.setCapitalizeHeadings(enabled) }

    fun setHighlightCurrentLine(enabled: Boolean) =
        viewModelScope.launch { settingsRepository.setHighlightCurrentLine(enabled) }

    fun setShowLineNumbers(enabled: Boolean) =
        viewModelScope.launch { settingsRepository.setShowLineNumbers(enabled) }

    fun setShowNotebookFileIcons(enabled: Boolean) =
        viewModelScope.launch { settingsRepository.setShowNotebookFileIcons(enabled) }

    fun setFlattenNotebookFolders(enabled: Boolean) =
        viewModelScope.launch { settingsRepository.setFlattenNotebookFolders(enabled) }

    fun setNotebookSortKey(key: com.rrajath.grove.coremodel.settings.NotebookSortKey) =
        viewModelScope.launch { settingsRepository.setNotebookSortKey(key) }

    fun setNotebookSortAscending(ascending: Boolean) =
        viewModelScope.launch { settingsRepository.setNotebookSortAscending(ascending) }

    /**
     * FlareIns' one-step task capture: append `* TODO <title>` to
     * `tasks/inbox.org`, index it immediately and reconcile reminders. The
     * composer clears its field optimistically; this runs off the main thread.
     */
    fun quickAddTask(title: String, scheduledToday: Boolean) = viewModelScope.launch(dispatchers.io) {
        val vault = vaultFlow.value ?: return@launch
        val trimmed = title.trim()
        if (trimmed.isEmpty()) return@launch
        val entry = buildString {
            append("* TODO ").append(trimmed)
            if (scheduledToday) {
                append("\n  SCHEDULED: ").append(OrgTimestamp(date = LocalDate.now()).format())
            }
        }
        vault.withWriteLock {
            val fileName = "inbox.org"
            val existing = vault.open(fileName)?.text.orEmpty()
            val newText = if (existing.isBlank()) {
                "$entry\n"
            } else {
                existing.trimEnd() + "\n\n" + entry + "\n"
            }
            val parsed = OrgParser.parse(newText)
            val written = vault.save(fileName, newText, parsed)
            app.reindexNow(fileName, newText, parsed, written)
            parsed.headlines.lastOrNull()?.let { created ->
                _quickAddCreated.value = CreatedTask(NoteRef(fileName, created.lineIndex), isNew = false)
            }
        }
    }

    /**
     * Tasks tab "+": append an empty TODO heading and let the host open it in the
     * org editor. A never-titled heading is discarded by the editor's blank-
     * heading path if the user backs out.
     */
    fun createTaskHeading() = viewModelScope.launch(dispatchers.io) {
        val vault = vaultFlow.value ?: return@launch
        vault.withWriteLock {
            val fileName = "inbox.org"
            val existing = vault.open(fileName)?.text.orEmpty()
            val entry = "* TODO "
            val newText = if (existing.isBlank()) {
                "$entry\n"
            } else {
                existing.trimEnd() + "\n\n" + entry + "\n"
            }
            val parsed = OrgParser.parse(newText)
            val written = vault.save(fileName, newText, parsed)
            app.reindexNow(fileName, newText, parsed, written)
            parsed.headlines.lastOrNull()?.let { created ->
                _quickAddCreated.value = CreatedTask(
                    NoteRef(fileName, created.lineIndex),
                    isNew = true,
                    titleFirst = true,
                )
            }
        }
    }

    fun completeOnboarding() = viewModelScope.launch {
        // A brand-new install has nothing "new" to report: stamp the current build as
        // already seen, in the same write that flips onboardingDone, so the What's New
        // modal never fires for someone who just onboarded (see setOnboardingDone).
        settingsRepository.setOnboardingDone(true, com.rrajath.grove.BuildConfig.VERSION_CODE)
    }

    private val _exactAlarmPrompt = MutableStateFlow(false)
    /** The one-time "Get reminders on time" dialog; see [ExactAlarmPrompt] for when. */
    val exactAlarmPrompt: StateFlow<Boolean> = _exactAlarmPrompt

    /** Called on every ON_RESUME (and when What's New closes, so the two never stack). */
    fun checkExactAlarmPrompt() = viewModelScope.launch(dispatchers.io) {
        val s = settingsRepository.settings.first()
        _exactAlarmPrompt.value = ExactAlarmPrompt.shouldShow(
            onboardingDone = s.onboardingDone,
            promptHandled = s.exactAlarmPromptHandled,
            remindersEnabled = s.remindersEnabled,
            morningBriefEnabled = s.morningBriefEnabled,
            hasFutureReminder = database.reminderDao().futureCount(System.currentTimeMillis()) > 0,
            notificationsEnabled = NotificationManagerCompat.from(app).areNotificationsEnabled(),
            canScheduleExact = AlarmScheduler.canScheduleExactAlarms(app),
        )
    }

    /** "Allow": never ask again; the caller opens the system page (needs an Activity context). */
    fun onExactAlarmPromptAllow() {
        _exactAlarmPrompt.value = false
        viewModelScope.launch { settingsRepository.markExactAlarmPromptHandled() }
    }

    /** "Not now" (or back): never ask again, but say where to turn it on later. */
    fun onExactAlarmPromptNotNow() {
        _exactAlarmPrompt.value = false
        viewModelScope.launch {
            settingsRepository.markExactAlarmPromptHandled()
            toast(R.string.settings_exact_alarm_later_hint, duration = android.widget.Toast.LENGTH_LONG)
        }
    }

    /** Which "NEW" feature badges are live (see `ui/newbadge`). */
    val newBadgeState: StateFlow<NewBadgeState> = settingsRepository.settings
        .map { NewBadgeState.from(it.newBadgeBaseline, it.seenNewFeatures) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), NewBadgeState.EMPTY)

    /** Record the "was I here before this feature?" baseline on first run; a no-op after that. */
    fun ensureNewBadgeBaseline() = viewModelScope.launch {
        settingsRepository.ensureNewBadgeBaseline(com.rrajath.grove.BuildConfig.VERSION_CODE)
    }

    fun markNewFeaturesSeen(ids: List<String>) =
        viewModelScope.launch { settingsRepository.markNewFeaturesSeen(ids) }

    /** Debug menu (Settings › Developer): re-arm every NEW badge for testing. */
    fun resetNewBadges() = viewModelScope.launch { settingsRepository.resetNewBadges() }

    fun setVaultTreeUri(uri: String) =
        viewModelScope.launch { settingsRepository.setVaultTreeUri(uri) }

    /** "Use anyway" on the non-local folder warning: don't ask again for [uri]. */
    fun ackProviderWarning(uri: String) =
        viewModelScope.launch { settingsRepository.ackProviderWarning(uri) }

    fun setSyncMode(mode: SyncMode) =
        viewModelScope.launch { settingsRepository.setSyncMode(mode) }

    fun setPeriodicSyncMinutes(minutes: Int) =
        viewModelScope.launch { settingsRepository.setPeriodicSyncMinutes(minutes) }

    /**
     * Also the target of Settings > Notes' always-visible "Apply (re-indexes all
     * notebooks)" action, so it forces a rebuild even when [config] is unchanged
     * from the persisted value: the DataStore-diff collector in
     * [GroveApplication] that reindexes on an actual keyword-config change
     * wouldn't otherwise fire for a no-op write.
     */
    fun setTodoKeywords(config: String) = viewModelScope.launch {
        settingsRepository.setTodoKeywords(config)
        sync.clearAndResync("todo keywords applied")
    }

    fun setIgnoreList(value: String) = viewModelScope.launch {
        settingsRepository.setIgnoreList(value)
        sync.clearAndResync("ignore list applied")
    }

    fun setDefaultPriority(priority: Char?) =
        viewModelScope.launch { settingsRepository.setDefaultPriority(priority) }

    fun setAddIdToNewNotes(enabled: Boolean) =
        viewModelScope.launch { settingsRepository.setAddIdToNewNotes(enabled) }

    fun setAddCreatedToNewNotes(enabled: Boolean) =
        viewModelScope.launch { settingsRepository.setAddCreatedToNewNotes(enabled) }

    fun setCaptureNotification(enabled: Boolean) =
        viewModelScope.launch { settingsRepository.setCaptureNotification(enabled) }

    fun setShareInsertPlacement(placement: NotePlacement) =
        viewModelScope.launch { settingsRepository.setShareInsertPlacement(placement) }

    fun setFetchSharedLinkTitles(enabled: Boolean) =
        viewModelScope.launch { settingsRepository.setFetchSharedLinkTitles(enabled) }

    /**
     * Route content shared into Grove (PRD §10) straight to the configured file:
     * a URL becomes a heading linking the fetched page title; long text becomes
     * an empty heading with the text as the body; short text becomes a heading.
     * Inserted at the top or bottom of the target file or heading (created if missing).
     */
    fun consumeSharedContent() {
        val payload = pendingShare.value ?: return
        pendingShare.value = null
        viewModelScope.launch { ShareIntake.consumeShare(shareIntake, payload) }
    }

    private suspend fun toast(
        message: String,
        duration: Int = android.widget.Toast.LENGTH_SHORT,
    ) = withContext(dispatchers.main) {
        android.widget.Toast.makeText(app, message, duration).show()
    }

    private suspend fun toast(
        @StringRes id: Int,
        vararg args: Any,
        duration: Int = android.widget.Toast.LENGTH_SHORT,
    ) = toast(app.getString(id, *args), duration)

    fun setOutlineToggle(toggle: OutlineToggle, enabled: Boolean) =
        viewModelScope.launch { settingsRepository.setOutlineToggle(toggle, enabled) }

    fun setShowPreface(enabled: Boolean) =
        viewModelScope.launch { settingsRepository.setShowPreface(enabled) }

    fun setShowPropertyDrawers(enabled: Boolean) =
        viewModelScope.launch { settingsRepository.setShowPropertyDrawers(enabled) }

    fun setNotebookDisplayNameMode(mode: NotebookDisplayNameMode) =
        viewModelScope.launch { settingsRepository.setNotebookDisplayNameMode(mode) }

    fun setAutoArchiveDoneItems(enabled: Boolean) =
        viewModelScope.launch { settingsRepository.setAutoArchiveDoneItems(enabled) }

    fun setAttachPhotoSize(size: com.rrajath.grove.coremodel.settings.AttachPhotoSize) =
        viewModelScope.launch { settingsRepository.setAttachPhotoSize(size) }

    fun setAttachImageWidth(mode: com.rrajath.grove.coremodel.settings.AttachImageWidth) =
        viewModelScope.launch { settingsRepository.setAttachImageWidth(mode) }

    fun setAttachImageWidthPx(px: Int) =
        viewModelScope.launch { settingsRepository.setAttachImageWidthPx(px) }

    /** An offer to move attachment folders next to notes into a new vault-root folder (Settings › Attachments). */
    data class AttachFolderMove(
        val from: String,
        val to: String,
        val found: com.rrajath.grove.attachlib.attach.PerNoteRoots,
        val moving: Boolean = false,
    )

    private val _attachFolderMove = MutableStateFlow<AttachFolderMove?>(null)
    val attachFolderMove: StateFlow<AttachFolderMove?> = _attachFolderMove

    /**
     * Stores the attachment folder. Switching from a folder next to each note
     * (`attach/`) to a vault-root one (`/attach/`) then looks for attachment
     * folders the old setting left next to notes and, when there are any,
     * offers to move them ([attachFolderMove]).
     */
    fun setAttachFolder(folder: String) = viewModelScope.launch {
        val old = settingsRepository.settings.first().attachFolder
        settingsRepository.setAttachFolder(folder)
        val oldConfig = com.rrajath.grove.attachlib.attach.AttachConfig.forFolder(old)
        val newConfig = com.rrajath.grove.attachlib.attach.AttachConfig.forFolder(folder)
        if (oldConfig.isVaultRoot || !newConfig.isVaultRoot) return@launch
        val store = attachStore() ?: return@launch
        val found = withContext(dispatchers.io) {
            runCatching {
                // Scan with the old folder; scanning and merging need no ID index.
                com.rrajath.grove.attachlib.attach.AttachmentLifecycle(store, com.rrajath.grove.attachlib.attach.IdHolders.None, oldConfig)
                    .perNoteRoots(exclude = newConfig.rootFor(""))
            }.getOrNull()
        }
        if (found != null && !found.isEmpty) _attachFolderMove.value = AttachFolderMove(old, folder, found)
    }

    /** Moves the folders [attachFolderMove] found into the vault-root folder, then toasts how it went. */
    fun moveAttachFolder() {
        val offer = _attachFolderMove.value?.takeIf { !it.moving } ?: return
        _attachFolderMove.value = offer.copy(moving = true)
        viewModelScope.launch {
            val dest = com.rrajath.grove.attachlib.attach.AttachConfig.forFolder(offer.to).rootFor("")
            val result = withContext(dispatchers.io) {
                runCatching {
                    val lifecycle = app.attachmentLifecycle()
                        ?: attachStore()?.let {
                            com.rrajath.grove.attachlib.attach.AttachmentLifecycle(
                                it, com.rrajath.grove.attachlib.attach.IdHolders.None, com.rrajath.grove.attachlib.attach.AttachConfig.forFolder(offer.to),
                            )
                        }
                    lifecycle?.mergeRootsInto(offer.found.roots, dest)
                }.getOrNull()
            }
            _attachFolderMove.value = null
            when {
                result == null -> toast(R.string.settings_attach_move_failed, duration = android.widget.Toast.LENGTH_LONG)
                result.notMoved == 0 -> toast(R.string.settings_attach_move_done, offer.to)
                else -> toast(
                    app.resources.getQuantityString(R.plurals.settings_attach_move_partial, result.notMoved, result.notMoved, offer.to),
                    duration = android.widget.Toast.LENGTH_LONG,
                )
            }
            sync.requestSync("attachments moved")
        }
    }

    /** Leaves the folders [attachFolderMove] found where they are. Ignored while the move runs. */
    fun keepAttachFolder() {
        if (_attachFolderMove.value?.moving == true) return
        _attachFolderMove.value = null
    }

    fun setAttachAutoTag(tag: String) =
        viewModelScope.launch { settingsRepository.setAttachAutoTag(tag) }

    fun setRemindersEnabled(enabled: Boolean) =
        viewModelScope.launch { settingsRepository.setRemindersEnabled(enabled) }

    fun setMorningBriefEnabled(enabled: Boolean) =
        viewModelScope.launch { settingsRepository.setMorningBriefEnabled(enabled) }

    fun setNotifyUntimedTasks(enabled: Boolean) =
        viewModelScope.launch { settingsRepository.setNotifyUntimedTasks(enabled) }

    fun setDefaultReminderTime(time: java.time.LocalTime) =
        viewModelScope.launch { settingsRepository.setDefaultReminderTime(time) }

    fun setReminderLeadTime(leadTime: ReminderLeadTime) =
        viewModelScope.launch { settingsRepository.setReminderLeadTime(leadTime) }

    fun setAgendaSwipeLeftAction(action: AgendaSwipeAction) =
        viewModelScope.launch { settingsRepository.setAgendaSwipeLeftAction(action) }

    fun setAgendaSwipeRightAction(action: AgendaSwipeAction) =
        viewModelScope.launch { settingsRepository.setAgendaSwipeRightAction(action) }

    fun setAgendaWidgetTransparency(transparency: Float) =
        viewModelScope.launch { settingsRepository.setAgendaWidgetTransparency(transparency) }

    fun setAgendaDeadlineWarningDays(days: Int) =
        viewModelScope.launch { settingsRepository.setAgendaDeadlineWarningDays(days) }

    fun setWeekStart(weekStart: WeekStart) =
        viewModelScope.launch { settingsRepository.setWeekStart(weekStart) }

    fun setOrgDateLocale(locale: DateLocalePreference) =
        viewModelScope.launch { settingsRepository.setOrgDateLocale(locale) }

    fun setUiDateLocale(locale: DateLocalePreference) =
        viewModelScope.launch { settingsRepository.setUiDateLocale(locale) }

    fun setAgendaWidgetDaysAhead(days: Int) =
        viewModelScope.launch { settingsRepository.setAgendaWidgetDaysAhead(days) }

    fun setAgendaWidgetShowFileName(show: Boolean) =
        viewModelScope.launch { settingsRepository.setAgendaWidgetShowFileName(show) }

    fun setAgendaWidgetShowTags(show: Boolean) =
        viewModelScope.launch { settingsRepository.setAgendaWidgetShowTags(show) }

    fun setAgendaWidgetShowPriority(show: Boolean) =
        viewModelScope.launch { settingsRepository.setAgendaWidgetShowPriority(show) }

    fun setAgendaWidgetFontSize(fontSize: FontSizePreference) =
        viewModelScope.launch { settingsRepository.setAgendaWidgetFontSize(fontSize) }

    companion object {
        val Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>, extras: CreationExtras): T {
                val app = extras[ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY]
                        as GroveApplication
                return AppViewModel(
                    app.settingsRepository,
                    app.searchRepository,
                    app.favoritesRepository,
                    app.database,
                    app.syncManager,
                    app.vault,
                    app.pendingShare,
                    app.dispatchers,
                    app,
                    app.clockService,
                ) as T
            }
        }
    }
}
