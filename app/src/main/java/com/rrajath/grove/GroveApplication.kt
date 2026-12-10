package com.rrajath.grove

import java.time.LocalDate
import com.rrajath.grove.attachlib.R as AttachR
import android.app.Application
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.text.format.DateFormat
import androidx.core.net.toUri
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import com.flareins.engine.Engine
import com.flareins.app.data.NotesSyncSettings
import com.flareins.app.data.RecoveryManager
import com.flareins.app.lan.LanService
import com.rrajath.grove.attachlib.attach.AttachmentImageLoader
import com.rrajath.grove.attachlib.attach.onConfigChange
import com.rrajath.grove.capture.ShortcutSyncer
import com.rrajath.grove.capturefeature.capture.SharedPayload
import com.rrajath.grove.capturefeature.capture.TemplatesRepository
import com.rrajath.grove.clock.ClockSurfaces
import com.rrajath.grove.clock.ClockService
import com.rrajath.grove.clock.asAgendaClock
import com.rrajath.grove.coremodel.clock.ClockStartSeconds
import com.rrajath.grove.clock.toRunningClocks
import com.rrajath.grove.data.FavoritesRepository
import com.rrajath.grove.coredata.data.GroveDatabase
import com.rrajath.grove.coredata.data.RoomNoteIndex
import com.rrajath.grove.coredata.data.RunningClockRow
import com.rrajath.grove.icon.AppIconManager
import com.rrajath.grove.icon.NotificationAppearance
import com.rrajath.grove.coreorg.org.DateLocales
import com.rrajath.grove.coreorg.org.LocalDates
import com.rrajath.grove.coreorg.org.OrgDocument
import com.rrajath.grove.coreorg.org.OrgKeywords
import com.rrajath.grove.reminders.AlarmScheduler
import com.rrajath.grove.reminders.ExactAlarmAccessWatcher
import com.rrajath.grove.reminders.ReminderDigestScheduler
import com.rrajath.grove.reminders.ReminderReconciler
import com.rrajath.grove.search.SearchRepository
import com.rrajath.grove.settings.SettingsRepository
import com.rrajath.grove.coremodel.settings.GroveSettings
import com.rrajath.grove.coremodel.settings.ThemePreference
import com.rrajath.grove.notes.BuiltInNotes
import com.rrajath.grove.notesfeature.ui.home.clearNoteThumbnailCache
import com.rrajath.grove.notesfeature.ui.notes.clearReaderImageCache
import com.rrajath.grove.coreui.ui.theme.isNightMode
import com.rrajath.grove.coreui.ui.theme.systemDarkThemeSupported
import com.rrajath.grove.coremodel.ui.util.UiText
import com.rrajath.grove.coreui.ui.util.resolve
import com.rrajath.grove.sync.SyncManager
import com.rrajath.grove.coreorg.vault.FileStore
import com.rrajath.grove.vault.IgnorePatterns
import com.rrajath.grove.vault.JvmFileStore
import com.rrajath.grove.vault.LineEndingFileStore
import com.rrajath.grove.vault.SafFileStore
import com.rrajath.grove.vault.SafNoteVaultBackend
import com.rrajath.grove.vault.SafVault
import com.rrajath.grove.vault.TestVaultHook
import com.rrajath.grove.coreorg.vault.Vault
import com.rrajath.grove.vault.VaultLocation
import com.rrajath.grove.vault.VaultMigration
import com.rrajath.grove.widgetfeature.widget.CaptureNotification
import com.rrajath.grove.widgetfeature.widget.ClockWidget
import com.rrajath.grove.widgetfeature.widget.LedgerWidget
import com.rrajath.grove.widgetfeature.widget.WidgetClockAction
import com.rrajath.grove.widgetfeature.widget.WidgetHost
import androidx.glance.appwidget.updateAll
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.withContext
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.sync.Mutex
import com.rrajath.grove.coremodel.AppDispatchers

/**
 * Composition root for app-wide singletons (manual DI; the app is small).
 *
 * `open` only so a Robolectric unit test can subclass it with a no-op
 * [onCreate] (`testing.TestGroveApplication`); production has exactly one
 * instance, created by the framework.
 */
/**
 * Historical ignore-file name from the now-superseded `.orgzlyignore`
 * mechanism (see [com.rrajath.grove.vault.IgnorePatterns]). Hardcoded as a
 * literal rather than a shared constant, since the class that used to own it
 * was deleted once every caller of it was migrated.
 */
private const val LEGACY_IGNORE_FILE_NAME = ".orgzlyignore"

open class GroveApplication : Application(), SingletonImageLoader.Factory,
    com.rrajath.grove.attachlib.attach.AttachmentHost,
    com.rrajath.grove.orgeditorui.ui.components.PlanningDatesHost,
    com.rrajath.grove.taskeditor.port.TaskEditorAppPort,
    WidgetHost {

    /** `:feature-widget`'s host port; the components cast the application to [WidgetHost]. */
    private val widgetHostDelegate: WidgetHost by lazy { com.rrajath.grove.ui.AppWidgetHost(this) }

    override val settings get() = widgetHostDelegate.settings
    override val savedSearches get() = widgetHostDelegate.savedSearches
    override val runningClocks get() = widgetHostDelegate.runningClocks
    override val search get() = widgetHostDelegate.search

    override fun mainIntent(): Intent = widgetHostDelegate.mainIntent()
    override fun mainIntent(uri: String): Intent = widgetHostDelegate.mainIntent(uri)
    override fun clockActionIntent(context: Context, action: WidgetClockAction, clock: com.rrajath.grove.coremodel.clock.RunningClock): Intent =
        widgetHostDelegate.clockActionIntent(context, action, clock)
    override fun displayStart(clock: com.rrajath.grove.coremodel.clock.RunningClock) = widgetHostDelegate.displayStart(clock)
    override fun widgetIconRes(syncWithTheme: Boolean, theme: ThemePreference): Int =
        widgetHostDelegate.widgetIconRes(syncWithTheme, theme)
    override suspend fun newOrgId(): String = widgetHostDelegate.newOrgId()
    override suspend fun reindexNow(fileName: String, text: String) = widgetHostDelegate.reindexNow(fileName, text)
    override fun requestSyncReindex(fileName: String, text: String, reason: String) =
        widgetHostDelegate.requestSyncReindex(fileName, text, reason)
    override suspend fun filesArchived(rewrites: List<com.rrajath.grove.attachlib.attach.FileRewrite>) =
        widgetHostDelegate.filesArchived(rewrites)

    /** Coil's singleton loader, built lazily on the first image request (attachments). */
    override fun newImageLoader(context: PlatformContext): ImageLoader = AttachmentImageLoader.build(context)

    override val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /**
     * FlareIns keeps the two libraries physically separate under one vault root:
     *
     *   vault/tasks/  → Bloom's Org engine (local only)
     *   vault/notes/  → FlareIns Markdown engine (LAN-synced)
     *
     * The task store is rooted at `tasks/`, so every existing Bloom task reader
     * sees a vault containing only task files and can never walk `notes/`.
     */
    val vaultRoot: File by lazy { File(filesDir, "flareins/vault").apply { mkdirs() } }
    val tasksRoot: File by lazy { File(vaultRoot, "tasks").apply { mkdirs() } }
    val notesRoot: File by lazy { File(vaultRoot, "notes").apply { mkdirs() } }
    val checkinsRoot: File by lazy { File(vaultRoot, "checkins").apply { mkdirs() } }
    val accountRoot: File by lazy { File(vaultRoot, "account").apply { mkdirs() } }

    /** The user-picked SAF vault, or null for the app-private default. */
    val vaultLocation: VaultLocation.Stored by lazy { VaultLocation.load(this) }

    /**
     * Markdown note engine. The index lives outside the vault, as in FlareIns:
     * it is a rebuildable cache, never the source of truth. Created lazily on
     * first use; the shipped Obsidian guide is seeded once in the background.
     */
    val notesEngine: Engine by lazy {
        val location = vaultLocation
        val safRoot = location.root
        val safNotesDoc = location.notesDocId
        Engine(
            vaultRoot = notesRoot,
            indexFile = File(filesDir, "flareins/index/notes.sqlite"),
            deviceName = getString(R.string.app_name),
            backend = if (safRoot != null && safNotesDoc != null) {
                SafNoteVaultBackend(this, safRoot, safNotesDoc)
            } else {
                null
            },
            recoveryRoot = if (safRoot != null && safNotesDoc != null) {
                File(filesDir, "flareins/recovery")
            } else {
                null
            },
        ).also { engine ->
            appScope.launch { BuiltInNotes.ensureGuide(this@GroveApplication, engine) }
        }
    }

    /** Notes-only LAN sync state; deliberately separate from Bloom's task settings. */
    val notesSyncSettings: NotesSyncSettings by lazy { NotesSyncSettings(this) }
    private val notesSyncGate = Mutex()

    /**
     * LAN synchronization over [notesRoot] only. It has no reference to the
     * task vault, so its manifest and file operations cannot reach `tasks/`.
     */
    val notesSync: LanService by lazy {
        LanService(
            context = this,
            engineProvider = { notesEngine },
            settings = notesSyncSettings,
            vaultGate = notesSyncGate,
            persistenceScope = appScope,
        )
    }

    /** Conflict resolution for the notes sync (keep local / remote / both). */
    val notesConflictManager: RecoveryManager by lazy {
        RecoveryManager(
            context = this,
            engineProvider = { notesEngine },
            onConflictsChanged = { notesSync.refreshConflicts() },
            onConflictResolved = { meta -> notesSync.broadcastResolution(meta) },
            onConflictRemoteContent = { record ->
                notesSync.fetchConflictContent(record.path, record.remoteHash)
            },
            nodeId = { notesSyncSettings.lanClientId },
            vaultGate = notesSyncGate,
        )
    }

    /**
     * Whether the phone is in dark mode, for app-scope code that resolves the
     * Light/Dark/System theme outside composition. Lazy: resources aren't
     * attached yet while fields initialize. Kept current by [onConfigurationChanged],
     * which only fires while the process is alive; consumers that act later
     * (icon alias at ON_STOP, notifications) read it then.
     */
    override val systemNightMode: MutableStateFlow<Boolean> by lazy {
        MutableStateFlow(resources.configuration.isNightMode())
    }

    /** Theme on screen right now: settings resolved against [systemNightMode]. */
    val resolvedSettingsTheme: Flow<Pair<GroveSettings, ThemePreference>> by lazy {
        combine(settingsRepository.settings, systemNightMode) { s, night ->
            s to s.themeSelection.resolve(night, systemDarkThemeSupported)
        }
    }

    /** What the widgets and ongoing notifications were last drawn with; set in [onCreate]. */
    private var surfaceConfig: SurfaceConfig? = null

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        // UI_HIDDEN and RUNNING_MODERATE are routine; keep caches warm for those
        // so returning to a note does not blink back through decoding.
        when (level) {
            ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW,
            ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL,
            ComponentCallbacks2.TRIM_MEMORY_MODERATE,
            ComponentCallbacks2.TRIM_MEMORY_COMPLETE,
            -> clearImageCaches()
            // Routine levels where the caches are worth keeping warm.
            ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE,
            ComponentCallbacks2.TRIM_MEMORY_BACKGROUND,
            ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN,
            -> Unit
        }
    }

    override fun onLowMemory() {
        super.onLowMemory()
        clearImageCaches()
    }

    private fun clearImageCaches() {
        clearReaderImageCache()
        clearNoteThumbnailCache()
        runCatching { SingletonImageLoader.get(this).memoryCache?.clear() }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        systemNightMode.value = newConfig.isNightMode()
        val config = SurfaceConfig.of(newConfig)
        if (config == surfaceConfig) return
        surfaceConfig = config
        // Widgets resolve colors, strings and direction when drawn, and so do the
        // clock and quick-capture notifications: a live widget session recomposes
        // on its own for night mode, but nothing redraws any of them for a new
        // language or direction (MainActivity handles both changes itself).
        appScope.launch {
            LedgerWidget().updateAll(this@GroveApplication)
            ClockWidget().updateAll(this@GroveApplication)
            clockSurfaces.refresh()
            if (settingsRepository.settings.first().captureNotification) {
                CaptureNotification.show(this@GroveApplication)
            }
        }
    }

    /** Real dispatchers, injected into ViewModels so tests can swap in a test one. */
    val dispatchers = AppDispatchers()

    val settingsRepository: SettingsRepository by lazy { SettingsRepository(this, appScope) }

    val templatesRepository: TemplatesRepository by lazy { TemplatesRepository(this) }

    /** App-owned services the `:feature-capture` module reads through its host port. */
    val captureHost: com.rrajath.grove.capturefeature.host.CaptureHost by lazy {
        com.rrajath.grove.ui.AppCaptureHost(this)
    }

    /** App-owned services the `:feature-agenda` module reads through its host port. */
    val agendaHost: com.rrajath.grove.agendafeature.host.AgendaHost by lazy {
        com.rrajath.grove.ui.agenda.AppAgendaHost(this)
    }

    /** The narrow clock port the agenda view model uses. */
    val agendaClock: com.rrajath.grove.agendafeature.host.AgendaClock by lazy {
        clockService.asAgendaClock()
    }

    val searchRepository: SearchRepository by lazy { SearchRepository(this) }

    val favoritesRepository: FavoritesRepository by lazy { FavoritesRepository(this) }

    /** Writes `<app name>-settings.json` (`bloom-settings.json`) into the backup folder (Restore reads it back through [find][com.rrajath.grove.settings.backup.SafBackupWriter.find]). */
    val autoBackupWriter: com.rrajath.grove.settings.backup.SafBackupWriter by lazy {
        com.rrajath.grove.settings.backup.SafBackupWriter(
            com.rrajath.grove.settings.backup.SafBackupDocuments(contentResolver),
            com.rrajath.grove.settings.backup.SafBackupWriter.fileNameFor(getString(R.string.app_name)),
        )
    }

    /** Settings > Backup > Automatic backup: change-driven, started in [onCreate], flushed on app background. */
    val autoBackupManager: com.rrajath.grove.settings.backup.AutoBackupManager by lazy {
        com.rrajath.grove.settings.backup.AutoBackupManager(
            scope = appScope,
            settings = settingsRepository,
            templates = templatesRepository.templates,
            favorites = favoritesRepository.favorites,
            savedSearches = searchRepository.savedSearches,
            writer = autoBackupWriter,
            status = settingsRepository,
            dispatchers = dispatchers,
        )
    }

    /**
     * Content shared into the app (PRD §10). Observed by the UI so it can be
     * routed into the configured file even when the app was already running.
     */
    val pendingShare = kotlinx.coroutines.flow.MutableStateFlow<SharedPayload?>(null)

    override val database: GroveDatabase by lazy { GroveDatabase.build(this) }

    /**
     * Days other notes already mention, for the shared planning-date picker in
     * `:org-editor-ui` (see [com.rrajath.grove.orgeditorui.ui.components.PlanningDatesHost]).
     * `distinctUntilChanged` on each Room source skips re-parsing every planned/
     * active timestamp when an unrelated column changed but these queries didn't.
     */
    override fun plannedDates(): Flow<Set<LocalDate>> = combine(
        database.indexDao().plannedTimestamps().distinctUntilChanged(),
        database.indexDao().plannedActiveTimestamps().distinctUntilChanged(),
    ) { planned, activeRows ->
        val days = planned.mapNotNullTo(mutableSetOf()) { com.rrajath.grove.coreorg.org.OrgTimestamp.parse(it)?.date }
        activeRows.forEach { row ->
            com.rrajath.grove.coreorg.org.OrgTimestamp.parseAll(row).forEach { ts ->
                var d = ts.date
                val end = ts.rangeEnd ?: ts.date
                while (!d.isAfter(end)) {
                    days.add(d)
                    d = d.plusDays(1)
                }
            }
        }
        days
    }.flowOn(Dispatchers.Default)

    /** Settings § Agenda "Start of week", for the shared date pickers. */
    override fun weekStart(): Flow<com.rrajath.grove.coremodel.settings.WeekStart> =
        settingsRepository.settings.map { it.weekStart }.distinctUntilChanged()

    /** Every `:ID:` Grove writes comes from here: checked against the index for vault uniqueness. */
    val orgIdAllocator: com.rrajath.grove.coreorg.org.OrgIdAllocator by lazy {
        com.rrajath.grove.coreorg.org.OrgIdAllocator(taken = { database.indexDao().orgIdTaken(it) })
    }

    /** Current TODO keyword config; parser consumers read this. */
    override val keywords: StateFlow<OrgKeywords> by lazy {
        settingsRepository.settings
            .map { it.todoKeywords }
            .distinctUntilChanged()
            .map { OrgKeywords.parse(it) }
            .stateIn(appScope, SharingStarted.Eagerly, OrgKeywords.DEFAULT)
    }

    /**
     * Tint for notification small icons, following "Sync App Icon with Theme".
     * Eagerly shared so notification builders running in a receiver can read
     * `.value` without suspending (see `icon/NotificationAppearance.kt`).
     *
     * [onCreate] touches this so the DataStore read starts at process start
     * rather than on the first notification: `stateIn` hands out its seed until
     * the upstream first emits, so a lazily-created flow would tint the very
     * first notification with the default mark regardless of the setting.
     */
    override val notificationMarkColor: StateFlow<Int> by lazy {
        resolvedSettingsTheme
            .map { (s, theme) -> AppIconManager.markColor(s.syncAppIconWithTheme, theme) }
            .distinctUntilChanged()
            .stateIn(
                appScope,
                SharingStarted.Eagerly,
                AppIconManager.markColor(enabled = false, theme = ThemePreference.LIGHT),
            )
    }

    val reminderReconciler: ReminderReconciler by lazy {
        ReminderReconciler(this, database.reminderDao())
    }

    val exactAlarmAccessWatcher: ExactAlarmAccessWatcher by lazy {
        ExactAlarmAccessWatcher(
            canScheduleExact = { AlarmScheduler.canScheduleExactAlarms(this) },
            lastKnown = { settingsRepository.settings.first().exactAlarmAccessLastKnown },
            storeLastKnown = { settingsRepository.setExactAlarmAccessLastKnown(it) },
            rearm = {
                reminderReconciler.rearmFuture()
                val settings = settingsRepository.settings.first()
                if (settings.remindersEnabled && settings.morningBriefEnabled) {
                    ReminderDigestScheduler.scheduleNext(this, settings.defaultReminderTime)
                }
            },
        )
    }

    // Coalesces bursts of onSyncCompleted calls (e.g. a run of outline swipes,
    // each now a single-file reindex per PERFORMANCE_AUDIT_2026-09-16 D2) into
    // at most one widget IPC push per second (D3), instead of one per edit.
    private val widgetRefreshRequests =
        MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    val syncManager: SyncManager by lazy {
        SyncManager(
            this, appScope, database,
            keywords = { keywords.value },
            onNotebookIndexed = ::onFileIndexed,
            onSyncCompleted = { result ->
                // Only prune on a real directory-diffed pass that actually saw a
                // removal: a null result means the sync failed (or was a targeted
                // single-file reindex), and an empty/stale notebook list there
                // would wrongly cancel live reminders.
                if (result != null && result.removed.isNotEmpty()) {
                    reminderReconciler.pruneRemovedFiles(
                        database.indexDao().notebooks().mapTo(HashSet()) { it.fileName },
                    )
                }
                // catchUpOverdue reconciles day-boundary rollover, not per-edit
                // state — reconcileFileReminders (onNotebookIndexed above)
                // already re-derives the touched file's own reminders on every
                // pass, reindex included. Only worth paying for on a full sync
                // that actually pulled something new.
                if (result != null && result.pulled.isNotEmpty()) {
                    reminderReconciler.catchUpOverdue()
                }
                widgetRefreshRequests.tryEmit(Unit)
            },
            withVaultWriteLock = { block -> vault.value?.withWriteLock { block() } ?: block() },
        )
    }

    /**
     * The task file store. With a user-picked SAF vault it reads/writes only
     * that vault's `tasks/` subtree; otherwise the task library lives under the
     * app-private `tasks/` directory. [TestVaultHook.root] still overrides both
     * for Maestro / macrobenchmark.
     */
    override val fileStore: StateFlow<FileStore?> by lazy {
        combine(
            settingsRepository.settings.map { it.ignoreList }.distinctUntilChanged(),
            TestVaultHook.root,
            // Like the ignore list, a new config builds a new store: fresh listing caches, and
            // SyncManager.attach requests the sync that reindexes under the new shard skip.
            // Null until settings load, so a store never exists under a stand-in config.
            attachConfigSource.config,
        ) { ignoreListText, testRoot, attachConfig ->
            val ignore = IgnorePatterns(ignoreListText)
            val attachRoots = attachConfig?.let { com.rrajath.grove.coreorg.attach.AttachSkipRoots.of(it.idDir, it.isVaultRoot) }
            val location = vaultLocation
            val safRoot = location.root
            val safTasksDoc = location.tasksDocId
            when {
                attachRoots == null -> null
                testRoot != null -> JvmFileStore(testRoot, ignore, attachRoots = attachRoots)
                safRoot != null && safTasksDoc != null -> SafFileStore(
                    context = this,
                    treeUri = safRoot,
                    ignore = ignore,
                    attachRoots = attachRoots,
                    rootDocIdOverride = safTasksDoc,
                )
                else -> JvmFileStore(tasksRoot, ignore, attachRoots = attachRoots)
            }?.let(::LineEndingFileStore)
        }.stateIn(appScope, SharingStarted.Eagerly, null)
    }

    /** Cached after a legacy SAF vault gets its lazily-created `checkins/` child. */
    @Volatile
    private var safCheckinsDocId: String? = null

    /**
     * The check-in library: one Org file per project under `checkins/`. Local
     * only, like tasks; not part of the notes LAN sync. Follows the task/notes
     * vault: a SAF vault gets its own `checkins/` subtree, otherwise the
     * app-private vault is used.
     */
    val checkinsStore: StateFlow<FileStore?> by lazy {
        combine(
            settingsRepository.settings.map { it.ignoreList }.distinctUntilChanged(),
            TestVaultHook.root,
            attachConfigSource.config,
        ) { ignoreListText, testRoot, attachConfig ->
            val ignore = IgnorePatterns(ignoreListText)
            val attachRoots = attachConfig?.let { com.rrajath.grove.coreorg.attach.AttachSkipRoots.of(it.idDir, it.isVaultRoot) }
            val location = vaultLocation
            val safRoot = location.root
            when {
                attachRoots == null -> null
                testRoot != null -> JvmFileStore(
                    File(testRoot, "checkins"),
                    ignore,
                    attachRoots = attachRoots,
                )
                safRoot != null -> {
                    val docId = safCheckinsDocId
                        ?: location.checkinsDocId?.takeIf { it.isNotBlank() }
                        ?: withContext(Dispatchers.IO) {
                            SafVault.ensureChild(this@GroveApplication, safRoot, "checkins")
                                ?.also { created ->
                                    // A SAF vault saved before check-ins moved into
                                    // the tree still has its projects in app storage.
                                    val copied = if (location.checkinsDocId.isNullOrBlank()) {
                                        runCatching {
                                            VaultMigration.copyPrivateInto(
                                                SafFileStore(
                                                    context = this@GroveApplication,
                                                    treeUri = safRoot,
                                                    ignore = ignore,
                                                    attachRoots = attachRoots,
                                                    rootDocIdOverride = created,
                                                ),
                                                checkinsRoot,
                                            )
                                        }.isSuccess
                                    } else {
                                        true
                                    }
                                    // Persist only after a successful migration; a
                                    // retry on the next launch can still copy.
                                    if (copied) {
                                        VaultLocation.saveCheckinsDocId(this@GroveApplication, created)
                                    }
                                }
                        }
                    if (docId == null) {
                        // The SAF tree is unreadable; keep check-ins usable locally.
                        JvmFileStore(checkinsRoot, ignore, attachRoots = attachRoots)
                    } else {
                        safCheckinsDocId = docId
                        SafFileStore(
                            context = this@GroveApplication,
                            treeUri = safRoot,
                            ignore = ignore,
                            attachRoots = attachRoots,
                            rootDocIdOverride = docId,
                        )
                    }
                }
                else -> JvmFileStore(checkinsRoot, ignore, attachRoots = attachRoots)
            }?.let(::LineEndingFileStore)
        }.stateIn(appScope, SharingStarted.Eagerly, null)
    }

    /** Cached after a legacy SAF vault gets its lazily-created `account/` child. */
    @Volatile
    private var safAccountDocId: String? = null

    /**
     * The accounting library: one `account.org` under `account/`. Local only,
     * like check-ins; it follows the task/notes vault and never joins LAN sync.
     */
    val accountStore: StateFlow<FileStore?> by lazy {
        combine(
            settingsRepository.settings.map { it.ignoreList }.distinctUntilChanged(),
            TestVaultHook.root,
            attachConfigSource.config,
        ) { ignoreListText, testRoot, attachConfig ->
            val ignore = IgnorePatterns(ignoreListText)
            val attachRoots = attachConfig?.let { com.rrajath.grove.coreorg.attach.AttachSkipRoots.of(it.idDir, it.isVaultRoot) }
            val location = vaultLocation
            val safRoot = location.root
            when {
                attachRoots == null -> null
                testRoot != null -> JvmFileStore(
                    File(testRoot, "account"),
                    ignore,
                    attachRoots = attachRoots,
                )
                safRoot != null -> {
                    val docId = safAccountDocId
                        ?: location.accountDocId?.takeIf { it.isNotBlank() }
                        ?: withContext(Dispatchers.IO) {
                            SafVault.ensureChild(this@GroveApplication, safRoot, "account")
                                ?.also { created ->
                                    // A SAF vault saved before accounting moved into
                                    // the tree still has its book in app storage.
                                    val copied = if (location.accountDocId.isNullOrBlank()) {
                                        runCatching {
                                            VaultMigration.copyPrivateInto(
                                                SafFileStore(
                                                    context = this@GroveApplication,
                                                    treeUri = safRoot,
                                                    ignore = ignore,
                                                    attachRoots = attachRoots,
                                                    rootDocIdOverride = created,
                                                ),
                                                accountRoot,
                                            )
                                        }.isSuccess
                                    } else {
                                        true
                                    }
                                    if (copied) {
                                        VaultLocation.saveAccountDocId(this@GroveApplication, created)
                                    }
                                }
                        }
                    if (docId == null) {
                        JvmFileStore(accountRoot, ignore, attachRoots = attachRoots)
                    } else {
                        safAccountDocId = docId
                        SafFileStore(
                            context = this@GroveApplication,
                            treeUri = safRoot,
                            ignore = ignore,
                            attachRoots = attachRoots,
                            rootDocIdOverride = docId,
                        )
                    }
                }
                else -> JvmFileStore(accountRoot, ignore, attachRoots = attachRoots)
            }?.let(::LineEndingFileStore)
        }.stateIn(appScope, SharingStarted.Eagerly, null)
    }

    override val vault: StateFlow<Vault?> by lazy {
        combine(fileStore, keywords) { store, kw -> store?.let { Vault(it, kw) } }
            .stateIn(appScope, SharingStarted.Eagerly, null)
    }

    /**
     * Runs attach copies on the main thread with I/O
     * on [AppDispatchers.io], so a copy finishes even after its editor closed;
     * then the links go into the file on disk instead of the editor buffer.
     */
    val attachmentCopyManager: com.rrajath.grove.attachlib.attach.AttachmentCopyManager by lazy {
        com.rrajath.grove.attachlib.attach.AttachmentCopyManager(
            scope = CoroutineScope(appScope.coroutineContext + dispatchers.main),
            io = dispatchers.io,
            store = { fileStore.value },
            opener = { uri -> contentResolver.openInputStream(uri.toUri()) },
            fallback = { done -> applyAttachToFile(done) },
            notify = { message ->
                android.widget.Toast.makeText(this, message.resolve(this), android.widget.Toast.LENGTH_SHORT).show()
            },
            photoProcessor = com.rrajath.grove.attachlib.attach.ImageTranscoder(java.io.File(cacheDir, "attach-transcode")),
            photoLongEdge = { settingsRepository.settings.first().attachPhotoSize.longEdge },
            onFilesAdded = { if (attachmentStatusCacheLazy.isInitialized()) attachmentStatusCache.invalidateMissing() },
        )
    }

    /**
     * The org-attach config (Settings § Attachments' attachment folder) every
     * attachment resolver, lookup and lifecycle uses.
     */
    override val attachConfigSource: com.rrajath.grove.attachlib.attach.AttachConfigSource by lazy {
        com.rrajath.grove.attachlib.attach.SettingsAttachConfigSource(
            settingsRepository.settings.map { it.attachFolder },
            appScope,
        )
    }

    /**
     * Read-mode attachment existence and image-size cache. Each finished sync drops its Missing entries, so a file that
     * Syncthing delivers later appears without reopening the note. Everything
     * is dropped when the app comes back to the foreground (files may have
     * changed outside it), after attachment moves and deletes, and Missing
     * entries after an attach copies files in.
     */
    private val attachmentStatusCacheLazy = lazy {
        com.rrajath.grove.attachlib.attach.AttachmentStatusCache().also { cache ->
            appScope.launch {
                syncManager.lastResult.drop(1).collect {
                    fileStore.value?.dropRawSnapshots()
                    cache.invalidateMissing()
                }
            }
            // Every cached answer was resolved under the old config.
            attachConfigSource.onConfigChange(appScope) { cache.clear() }
        }
    }
    override val attachmentStatusCache: com.rrajath.grove.attachlib.attach.AttachmentStatusCache by attachmentStatusCacheLazy

    /** Attach display settings read by the attach module's rendering layer. */
    override val attachmentDisplay: StateFlow<com.rrajath.grove.attachlib.attach.AttachDisplaySettings?> by lazy {
        settingsRepository.settings
            .map {
                com.rrajath.grove.attachlib.attach.AttachDisplaySettings(it.attachImageWidth, it.attachImageWidthPx)
            }
            .stateIn(appScope, SharingStarted.Eagerly, null)
    }

    /** I/O dispatcher for the attach module's rendering/lookup work. */
    override val attachmentIo: kotlinx.coroutines.CoroutineDispatcher get() = dispatchers.io

    /** Existence checks for outline and search attachment chips; shares [attachmentStatusCache]. */
    override val previewChipChecker: com.rrajath.grove.attachlib.attach.PreviewChipChecker by lazy {
        com.rrajath.grove.attachlib.attach.PreviewChipChecker(
            store = { fileStore.value },
            config = { attachConfigSource.current() },
            cache = attachmentStatusCache,
            loadDoc = { file -> vault.value?.open(file) },
            io = dispatchers.io,
        )
    }

    /**
     * Keeps attach dirs with their notes on notebook/folder moves and deletes,
     * heading deletes, and refiles (null before a vault is picked). One instance per store, so its
     * operations stay serialized. Read synchronously from [fileStore]'s current
     * value; see [com.rrajath.grove.attachlib.attach.AttachmentLifecycleSource] for why it
     * is not a StateFlow.
     */
    override fun attachmentLifecycle(): com.rrajath.grove.attachlib.attach.AttachmentLifecycle? = attachmentLifecycles.current()

    override fun attachConfig(): com.rrajath.grove.attachlib.attach.AttachConfig = attachConfigSource.current()

    override fun string(id: Int, vararg args: Any): String = getString(id, *args)

    override suspend fun openAttachment(
        store: com.rrajath.grove.coreorg.vault.FileStore,
        path: String,
    ): com.rrajath.grove.attachlib.attach.AttachmentIntents.Result =
        com.rrajath.grove.attachlib.attach.AttachmentIntents.open(this, store, path)

    private val attachmentLifecycles = com.rrajath.grove.attachlib.attach.AttachmentLifecycleSource(
        enabled = true,
        store = { fileStore.value },
        config = { attachConfigSource.current() },
        create = { store, config ->
            com.rrajath.grove.attachlib.attach.AttachmentLifecycle(
                store, roomIdHolders, config,
                onChanged = { if (attachmentStatusCacheLazy.isInitialized()) attachmentStatusCache.clear() },
            )
        },
    )

    private val roomIdHolders = com.rrajath.grove.attachlib.attach.IdHolders { ids ->
        ids.distinct().chunked(400)
            .flatMap { database.indexDao().filesHoldingOrgIds(it) }
            .groupBy({ it.orgId }, { it.fileName })
            .mapValues { it.value.toSet() }
    }

    /** Moves attach dirs after refiles and archives across directories; see [attachmentLifecycle]. */
    override val attachmentFollow: com.rrajath.grove.attachlib.attach.AttachmentFollow =
        com.rrajath.grove.attachlib.attach.AttachmentFollow { writes, action ->
            appScope.launch {
                val lifecycle = attachmentLifecycle() ?: return@launch
                // The lifecycle's onChanged drops the status cache.
                val result = runCatching { lifecycle.followMovedOwners(writes) }.getOrNull() ?: return@launch
                if (result.failed > 0) {
                    val text = resources.getQuantityString(action.failedRes, result.failed, result.failed)
                    withContext(dispatchers.main) {
                        android.widget.Toast.makeText(
                            this@GroveApplication, text, android.widget.Toast.LENGTH_SHORT,
                        ).show()
                    }
                }
            }
        }

    /** Moves attach dirs after an editor save changed a `:DIR:`; see [com.rrajath.grove.attachlib.attach.AttachDirChange]. */
    val attachDirMoves: com.rrajath.grove.attachlib.attach.AttachDirMoves = object : com.rrajath.grove.attachlib.attach.AttachDirMoves {
        override suspend fun detect(
            orgFile: String,
            baseline: List<com.rrajath.grove.attachlib.attach.AttachOwner>,
            after: com.rrajath.grove.coreorg.org.OrgDocument,
        ): List<com.rrajath.grove.attachlib.attach.AttachDirChange> {
            val store = fileStore.value ?: return emptyList()
            return withContext(dispatchers.io) {
                runCatching {
                    com.rrajath.grove.attachlib.attach.AttachDirChangeDetector(
                        com.rrajath.grove.attachlib.attach.AttachmentFiles(store),
                        attachConfigSource.current(),
                        indexedOwners = { database.indexDao().attachOwners() },
                    ).detect(orgFile, baseline, after)
                }.getOrDefault(emptyList())
            }
        }

        override suspend fun apply(
            changes: List<com.rrajath.grove.attachlib.attach.AttachDirChange>,
        ): com.rrajath.grove.attachlib.attach.AttachMoveOutcome {
            if (changes.none { it is com.rrajath.grove.attachlib.attach.AttachDirChange.Move }) {
                return com.rrajath.grove.attachlib.attach.AttachMoveOutcome()
            }
            // The app scope owns the work, so leaving the editor can't cancel a half-done move.
            val job = appScope.async(dispatchers.io) {
                val lifecycle = attachmentLifecycle() ?: return@async com.rrajath.grove.attachlib.attach.AttachMoveOutcome(failed = changes.size)
                // The lifecycle's onChanged drops the status cache.
                runCatching { lifecycle.applyDirChanges(changes) }
                    .getOrElse { com.rrajath.grove.attachlib.attach.AttachMoveOutcome(failed = changes.size) }
            }
            val outcome = job.await()
            if (outcome.failed > 0) {
                val text = resources.getQuantityString(AttachR.plurals.attach_move_failed, outcome.failed, outcome.failed)
                withContext(dispatchers.main) {
                    android.widget.Toast.makeText(
                        this@GroveApplication, text, android.widget.Toast.LENGTH_SHORT,
                    ).show()
                }
            }
            return outcome
        }
    }

    private suspend fun applyAttachToFile(done: com.rrajath.grove.attachlib.attach.AttachDone): UiText? =
        com.rrajath.grove.attachlib.attach.applyAttachDoneToFile(vault.value, done) { file, text ->
            syncManager.requestReindex(file, text, "attach")
        }

    private val fileIndexedEvents =
        MutableSharedFlow<String>(extraBufferCapacity = 16, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /**
     * The name of every file just (re)indexed: by a full sync pass, a
     * single-file reindex, or [reindexNow]. A screen holding a parsed document
     * reloads it from here, so a write it didn't make (the clock notification,
     * the widget, Syncthing) can't be overwritten by its next edit.
     */
    val fileIndexed: SharedFlow<String> get() = fileIndexedEvents

    private suspend fun onFileIndexed(fileName: String, doc: com.rrajath.grove.coreorg.org.OrgDocument) {
        reconcileFileReminders(fileName, doc)
        fileIndexedEvents.tryEmit(fileName)
    }

    /**
     * The index's open-clock rows, one Room observer shared by [clockService],
     * [clockSurfaces] and live Clock widgets, so each index write re-runs the
     * query once rather than once per collector. Decisions read the DAO fresh.
     */
    val runningClockRows: SharedFlow<List<RunningClockRow>> by lazy {
        database.indexDao().runningClocks().shareIn(appScope, SharingStarted.WhileSubscribed(), replay = 1)
    }

    /** The one running clock (see `clock` package); every clock edit goes through it. */
    val clockService: ClockService by lazy {
        ClockService(
            vault = vault,
            runningRows = runningClockRows,
            readRunningRows = { database.indexDao().runningClocks().first() },
            settings = settingsRepository,
            reindex = { fileName, text, doc, written ->
                // Straight into Room, so the notification and widget follow even
                // before the sync engine attaches. One parse per write: a queued
                // syncManager.requestReindex would index the same text again, so
                // only its agenda-widget nudge is kept.
                reindexNow(fileName, text, parsed = doc, written = written)
                widgetRefreshRequests.tryEmit(Unit)
            },
            scope = appScope,
            startSeconds = ClockStartSeconds(ClockStartSeconds.PrefsStore(this)),
        )
    }

    private suspend fun reconcileFileReminders(fileName: String, doc: com.rrajath.grove.coreorg.org.OrgDocument) {
        val settings = settingsRepository.settings.first()
        reminderReconciler.reconcileFile(
            fileName, doc, settings.defaultReminderTime, settings.remindersEnabled,
            settings.reminderLeadTime, settings.notifyUntimedTasks,
        )
    }

    /**
     * Indexes [fileName] into Room right now from [text] the caller just wrote to
     * the vault, instead of waiting on [syncManager]'s async, revision-diffed
     * sync pass. That pass is fire-and-forget ([SyncManager.requestSync] returns
     * before it finishes) and, worse, a complete no-op if it runs before
     * [syncManager] has been `attach`ed yet - which a widget action can easily
     * hit, since it may be reviving a process Android had killed in the
     * background, racing [fileStore]'s async DataStore read. The ledger widget's
     * mark-done/quick-add actions call this right after [Vault.save] so their
     * own immediate `LedgerWidget().updateAll()` is guaranteed to see the edit,
     * rather than depending on a sync pass that might not land for a while, or
     * at all.
     */
    @OptIn(kotlinx.coroutines.FlowPreview::class)
    private suspend fun collectWidgetRefreshRequests() {
        widgetRefreshRequests.debounce(1_000).collect {
            LedgerWidget().updateAll(this@GroveApplication)
        }
    }

    /**
     * Index [fileName] as [text] now. [parsed], when given, is [text]'s parse and
     * [written] the entry stat'd right after writing it, so neither is redone.
     */
    suspend fun reindexNow(
        fileName: String,
        text: String,
        parsed: OrgDocument? = null,
        written: com.rrajath.grove.coreorg.vault.FileEntry? = null,
    ) {
        // Non-.org files (an `agenda.org_archive` archive target) stay out of the index, like a full sync.
        if (!fileName.endsWith(".org")) return
        val store = fileStore.value
            ?: return run { android.util.Log.w("GroveWidget", "reindexNow: fileStore null for $fileName") }
        val stat = written ?: store.stat(fileName)
            ?: return run { android.util.Log.w("GroveWidget", "reindexNow: stat null for $fileName") }
        // stat's name is the real spelling on a case-insensitive store.
        val conflictFileName = database.indexDao().conflictFileNameFor(stat.name)
        RoomNoteIndex(database, keywords = { keywords.value }, onIndexed = ::onFileIndexed).indexNotebook(
            fileName = stat.name,
            revision = "${stat.lastModified}:${stat.size}",
            text = text,
            lastModified = stat.lastModified,
            conflictFileName = conflictFileName,
            parsed = parsed,
        )
    }

    /** The clock notification and widget, following the index's open clocks (see `clock` package). */
    val clockSurfaces: ClockSurfaces by lazy {
        ClockSurfaces(
            running = runningClockRows.map { rows -> rows.toRunningClocks() },
            notificationEnabled = settingsRepository.settings.map { it.clockNotification },
            openDoc = { fileName ->
                val v = vault.value ?: withTimeoutOrNull(5_000) { vault.filterNotNull().first() }
                v?.open(fileName)
            },
            renderer = ClockSurfaces.androidRenderer(this),
        )
    }

    override fun onCreate() {
        super.onCreate()
        surfaceConfig = SurfaceConfig.of(resources.configuration)

        // Warm the notification tint before anything can post a notification.
        notificationMarkColor

        // Reader-facing dates follow the device locale's word order (or English when chosen).
        // Robolectric runs `onCreate` for tests that need the real Application type.
        // Its ICU best-pattern resolver abbreviates weekdays/months differently from
        // the JVM fallback the date tests assert, and [LocalDates.bestPattern] is
        // process-wide, so setting it there leaks into later plain-JVM test classes.
        // Real devices (any non-Robolectric fingerprint) still get CLDR word order.
        // i18n: JVM name, not UI
        if (System.getProperty("java.vm.name") == "Dalvik") {
            LocalDates.bestPattern = { locale, skeleton -> DateFormat.getBestDateTimePattern(locale, skeleton) }
        }
        appScope.launch {
            settingsRepository.settings.collect { s ->
                DateLocales.orgOverride = s.orgDateLocale.toLocaleOverride()
                DateLocales.uiOverride = s.uiDateLocale.toLocaleOverride()
            }
        }

        appScope.launch { collectWidgetRefreshRequests() }

        // Build the notes index off the main thread. It is a rebuildable cache,
        // so a failure here must never block the task/agenda path.
        appScope.launch(Dispatchers.IO) {
            runCatching { notesEngine.reconcile() }
        }

        // Re-arm the optional notes-only background sync after app updates.
        com.rrajath.grove.notes.NotesSyncScheduler.configure(
            this,
            notesSyncSettings.lanBackgroundSyncEnabled,
        )

        // If the user opted into auto reconnect, resume the last paired desktop
        // quietly. Discovery still only starts when the sync screen opens.
        appScope.launch(Dispatchers.IO) {
            if (notesSyncSettings.autoConnectEnabled) {
                runCatching { notesSync.resumeLastSession() }
            }
        }

        appScope.launch {
            // .orgzlyignore is superseded by the ignoreList setting (see
            // IgnorePatterns). Import its lines into
            // ignoreList exactly once, then never read the file again — the file
            // itself is left on disk, untouched.
            val store = fileStore.filterNotNull().first()
            val settings = settingsRepository.settings.first()
            if (!settings.ignoreListImportCheckDone) {
                val legacyText = runCatching { store.read(LEGACY_IGNORE_FILE_NAME) }.getOrNull()
                val imported = legacyText
                    ?.lineSequence()
                    ?.map { it.trim() }
                    ?.filter { it.isNotEmpty() && !it.startsWith("#") && !it.startsWith("!") }
                    ?.toList()
                    ?: emptyList()
                // Always write both flags explicitly (not just on the true
                // branch) so this corrects any stale value left over from a
                // prior buggy run — e.g. an older build that unconditionally
                // marked ignoreListImportedFromFile true regardless of outcome.
                // This block only ever runs once per install (guarded by
                // ignoreListImportCheckDone above), so it's the one chance to
                // make the persisted flags authoritative.
                settingsRepository.setIgnoreListImportedFromFile(imported.isNotEmpty())
                settingsRepository.setIgnoreListLegacyFileEmpty(imported.isEmpty() && legacyText != null)
                if (imported.isNotEmpty()) {
                    val merged = (settings.ignoreList.lineSequence().filter { it.isNotBlank() } + imported)
                        .distinct()
                        .joinToString("\n")
                    settingsRepository.setIgnoreList(merged)
                }
                settingsRepository.markIgnoreListImportCheckDone()
            }
        }

        appScope.launch {
            // Notifications bake in their color at post time, so a theme switch
            // would otherwise leave everything already in the shade wearing the
            // previous theme's mark while the launcher icon had moved on.
            // Read off the settings flow directly (not [notificationMarkColor]):
            // that flow is eagerly seeded with a hardcoded light/disabled color
            // before settings ever load, so for anyone whose actual settings
            // differ from that seed, its first *real* emission is a second
            // distinct value that drop(1) wouldn't catch, re-tinting every
            // notification-eligible asset on every cold start. The settings
            // flow's first emission is genuinely the persisted startup value,
            // which drop(1) here correctly skips.
            resolvedSettingsTheme
                .map { (s, theme) -> AppIconManager.markColor(s.syncAppIconWithTheme, theme) }
                .distinctUntilChanged()
                .drop(1)
                .collect { NotificationAppearance.retintActive(this@GroveApplication) }
        }

        appScope.launch {
            // Wait for a real settings read before wiring up sync triggers.
            // [fileStore] and [keywords] are independent `stateIn` flows each
            // doing their own async DataStore read; without this wait,
            // [syncManager.attach] can fire (and index every notebook) while
            // [keywords] is still on its `OrgKeywords.DEFAULT` seed, baking a
            // wrong `keyword`/`isDone` into Room for any custom TODO keyword
            // until the next full reindex.
            //
            // Awaiting `settings.first()` alone is NOT enough (this was the gap
            // in the previous fix, commits 343f65b/fd1dc85): it only guarantees
            // DataStore's Preferences are cached in memory. [keywords] is a
            // separate `by lazy` `stateIn(..., Eagerly, OrgKeywords.DEFAULT)`
            // that nothing here has touched yet - [syncManager]'s constructor
            // only stores the `{ keywords.value }` closure, it doesn't call it.
            // That closure's first-ever invocation happens synchronously deep
            // inside `RoomNoteIndex.indexNotebook`, during the very sync this
            // `attach` triggers, with no suspension point in between. `stateIn`
            // hands out its `DEFAULT` seed the instant the flow is *created*,
            // regardless of how much wall-clock time has passed - so a purely
            // time-based "it'll probably have caught up by then" assumption
            // (which is all the previous fix provided) is still a race. Block
            // explicitly on [keywords] itself until it has actually emitted the
            // value derived from the settings just read, so every reader from
            // this point on (including this sync's indexing pass) sees the real
            // config instead of the seed.
            val settings = settingsRepository.settings.first()
            // Timeout is a belt-and-suspenders fallback only (e.g. settings
            // changing again in the split second between the two reads above
            // would otherwise wait for an [OrgKeywords] value that never
            // arrives); it should resolve almost immediately since DataStore's
            // Preferences are already cached by the read above.
            withTimeoutOrNull(5_000) {
                keywords.first { it == OrgKeywords.parse(settings.todoKeywords) }
            }
            fileStore.collect { syncManager.attach(it) }
        }
        appScope.launch {
            // Keyword config changes how files parse; rebuild the index.
            // Read off the settings flow directly (not [keywords]): that flow
            // is eagerly seeded with OrgKeywords.DEFAULT before settings ever
            // load, so for anyone whose todoKeywords differs from the compiled
            // default, its first *real* emission is a second distinct value
            // that drop(1) wouldn't catch, wiping and rebuilding the whole
            // index on every cold start. The settings flow itself has no seed
            // to trip over: its first emission is genuinely the persisted
            // startup value, which drop(1) here correctly skips.
            settingsRepository.settings
                .map { it.todoKeywords }
                .distinctUntilChanged()
                .drop(1)
                .collect { syncManager.clearAndResync("keyword config changed") }
        }
        appScope.launch {
            settingsRepository.settings
                .map { it.syncMode to it.periodicSyncMinutes }
                .distinctUntilChanged()
                .collect { (mode, minutes) -> syncManager.schedulePeriodic(mode, minutes) }
        }

        // Re-posts the clock notification on every app start the index shows an open clock.
        appScope.launch { clockSurfaces.follow() }
        // Reminders still showing get the Clock in that matches the clocks now open.
        appScope.launch {
            com.rrajath.grove.reminders.ReminderClockInRefresh(
                running = clockService.running,
                shownIds = { com.rrajath.grove.reminders.ReminderClockInRefresh.shownIds(this@GroveApplication) },
                reminders = { database.reminderDao().all() },
                repost = { reminder, clocks ->
                    com.rrajath.grove.reminders.ReminderNotification.show(this@GroveApplication, reminder, clocks, quiet = true)
                },
            ).follow()
        }

        appScope.launch {
            settingsRepository.settings
                .map { it.captureNotification }
                .distinctUntilChanged()
                .collect { enabled ->
                    if (enabled) CaptureNotification.show(this@GroveApplication)
                    else CaptureNotification.hide(this@GroveApplication)
                }
        }

        // App-start safety net: fire anything overdue that was missed while the
        // process was dead, and pick up reminders that were only waiting on a
        // permission grant. DB-only: doesn't need the vault to be ready.
        appScope.launch {
            reminderReconciler.onAppStart(database.indexDao().notebooks().mapTo(HashSet()) { it.fileName })
            exactAlarmAccessWatcher.check()
        }

        appScope.launch {
            // "Enable reminders" toggled off cancels everything immediately rather
            // than waiting for the next per-file reconcile; toggled back on (or the
            // default reminder time / lead time changing, both of which affect
            // trigger times, or the "notify for tasks without a time" toggle) re-scans
            // every already-indexed notebook.
            settingsRepository.settings
                .map {
                    ReminderReconcileKeys(
                        it.remindersEnabled, it.defaultReminderTime, it.reminderLeadTime, it.notifyUntimedTasks,
                    )
                }
                .distinctUntilChanged()
                .drop(1)
                .collect { (enabled, defaultTime, leadTime, notifyUntimed) ->
                    if (!enabled) {
                        reminderReconciler.disableAll()
                    } else {
                        val vault = vault.value ?: return@collect
                        val documents = database.indexDao().notebooks()
                            .mapNotNull { nb -> vault.open(nb.fileName)?.let { nb.fileName to it } }
                            .toMap()
                        reminderReconciler.reconcileAll(documents, defaultTime, enabled, leadTime, notifyUntimed)
                    }
                }
        }

        appScope.launch {
            // The Agenda ledger widget only redraws when explicitly told to (see
            // LedgerWidget's provideGlance doc); transparency/days-ahead are purely
            // cosmetic to it, so nudge it here instead of waiting for the next sync.
            settingsRepository.settings
                .map { Triple(it.agendaWidgetTransparency, it.agendaWidgetDaysAhead, it.uiDateLocale) }
                .distinctUntilChanged()
                .drop(1)
                .collect { LedgerWidget().updateAll(this@GroveApplication) }
        }

        appScope.launch {
            // The daily digest ("You have X tasks due today") is a single alarm
            // independent of the per-heading ones above, no drop(1): the very
            // first emission (current settings on cold start) must (re)arm it too,
            // since AlarmManager alarms don't survive a process being killed.
            settingsRepository.settings
                .map { Triple(it.remindersEnabled, it.morningBriefEnabled, it.defaultReminderTime) }
                .distinctUntilChanged()
                .collect { (remindersEnabled, morningBriefEnabled, defaultTime) ->
                    if (remindersEnabled && morningBriefEnabled) {
                        ReminderDigestScheduler.scheduleNext(this@GroveApplication, defaultTime)
                    } else {
                        ReminderDigestScheduler.cancel(this@GroveApplication)
                    }
                }
        }

        appScope.launch {
            // Long-press launcher shortcuts mirror the configured capture
            // templates, so add/edit/delete/reorder in Settings is reflected
            // immediately (including DataStore's initial emission on cold start).
            // Shortcut icon colors follow the same theme + sync-with-icon gate
            // as the launcher icon itself (AppIconManager), so both stay in sync.
            combine(
                templatesRepository.templates,
                resolvedSettingsTheme
                    .map { (s, theme) -> theme to s.syncAppIconWithTheme }
                    .distinctUntilChanged(),
            ) { templates, (theme, iconThemed) -> Triple(templates, theme, iconThemed) }
                .distinctUntilChanged()
                .collect { (templates, theme, iconThemed) ->
                    ShortcutSyncer.sync(this@GroveApplication, templates, theme, iconThemed)
                }
        }

        autoBackupManager.start()

        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                appScope.launch {
                    syncManager.onAppForeground(settingsRepository.settings.first().syncMode)
                }
                // Back from system Settings (or anywhere) with exact-alarm access
                // changed: re-arm so existing alarms switch exact/inexact.
                appScope.launch { exactAlarmAccessWatcher.check() }
                // The clock notification may have been swiped away (Android 14+
                // allows it even while ongoing) with nothing since to put it back.
                appScope.launch { clockSurfaces.refresh() }
                // Attachments may have changed while we were away; re-check them.
                if (attachmentStatusCacheLazy.isInitialized()) {
                    fileStore.value?.dropRawSnapshots()
                    attachmentStatusCache.clear()
                }
            }

            override fun onStop(owner: LifecycleOwner) {
                appScope.launch {
                    syncManager.onAppBackground(settingsRepository.settings.first().syncMode)
                }
                // A change still inside the 2 s debounce would be lost if the process dies now.
                appScope.launch { autoBackupManager.flush() }
            }
        })
    }
}

/** The settings whose change forces a full re-scan of every notebook's reminders. */
private data class ReminderReconcileKeys(
    val enabled: Boolean,
    val defaultTime: java.time.LocalTime,
    val leadTime: com.rrajath.grove.coremodel.settings.ReminderLeadTime,
    val notifyUntimed: Boolean,
)
