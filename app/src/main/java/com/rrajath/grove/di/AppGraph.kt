package com.rrajath.grove.di

import com.flareins.app.data.NotesSyncSettings
import com.flareins.app.data.RecoveryManager
import com.flareins.app.lan.LanService
import com.flareins.engine.Engine
import com.rrajath.grove.clock.ClockService
import com.rrajath.grove.clock.ClockSurfaces
import com.rrajath.grove.clock.asAgendaClock
import com.rrajath.grove.coredata.data.GroveDatabase
import com.rrajath.grove.coredata.data.RunningClockRow
import com.rrajath.grove.coreorg.org.OrgDocument
import com.rrajath.grove.coreorg.org.OrgKeywords
import com.rrajath.grove.coreorg.vault.FileEntry
import com.rrajath.grove.coreorg.vault.FileStore
import com.rrajath.grove.coreorg.vault.Vault
import com.rrajath.grove.coreorg.vault.VaultGate
import com.rrajath.grove.coremodel.AppDispatchers
import com.rrajath.grove.coremodel.settings.GroveSettings
import com.rrajath.grove.coremodel.settings.ThemePreference
import com.rrajath.grove.coreui.ui.theme.isNightMode
import com.rrajath.grove.coreui.ui.theme.systemDarkThemeSupported
import com.rrajath.grove.coreui.ui.util.resolve
import com.rrajath.grove.icon.AppIconManager
import com.rrajath.grove.reminders.ExactAlarmAccessWatcher
import com.rrajath.grove.reminders.ReminderReconciler
import com.rrajath.grove.search.SearchRepository
import com.rrajath.grove.settings.SettingsRepository
import com.rrajath.grove.settings.backup.AutoBackupManager
import com.rrajath.grove.settings.backup.BackupCatalog
import com.rrajath.grove.settings.backup.SafBackupWriter
import com.rrajath.grove.sync.SyncManager
import com.rrajath.grove.vault.VaultLocation
import java.io.File
import java.time.LocalDate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/**
 * The application object graph: every process-wide singleton, owned here and
 * built lazily. Domain assemblies live in their own graphs —
 * [VaultGraph], [SyncGraph], [ReminderGraph], [AttachmentGraph], [ClockGraph]
 * and [BackupGraph] — so this class stays a stable façade for the rest of the
 * app while each area can be read (and changed) on its own.
 *
 * Lives behind [com.rrajath.grove.GroveApplication], which keeps the public
 * lookups stable for screens and host ports.
 */
class AppGraph(val app: com.rrajath.grove.GroveApplication) {

    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** Real dispatchers, injected into ViewModels so tests can swap in a test one. */
    val dispatchers = AppDispatchers()

    // ---- Domain assemblies -------------------------------------------------

    private val vaultGraph: VaultGraph by lazy(LazyThreadSafetyMode.NONE) { VaultGraph(this) }
    internal val syncGraph: SyncGraph by lazy(LazyThreadSafetyMode.NONE) { SyncGraph(this) }
    internal val reminderGraph: ReminderGraph by lazy(LazyThreadSafetyMode.NONE) { ReminderGraph(this) }
    private val attachmentGraph: AttachmentGraph by lazy(LazyThreadSafetyMode.NONE) { AttachmentGraph(this) }
    private val clockGraph: ClockGraph by lazy(LazyThreadSafetyMode.NONE) { ClockGraph(this) }
    private val backupGraph: BackupGraph by lazy(LazyThreadSafetyMode.NONE) { BackupGraph(this) }

    /** Whether the phone is in dark mode, for app-scope code that resolves the Light/Dark/System theme outside composition. */
    val systemNightMode: MutableStateFlow<Boolean> by lazy {
        MutableStateFlow(app.resources.configuration.isNightMode())
    }

    /** Theme on screen right now: settings resolved against [systemNightMode]. */
    val resolvedSettingsTheme: Flow<Pair<GroveSettings, ThemePreference>> by lazy {
        combine(settingsRepository.settings, systemNightMode) { s, night ->
            s to s.themeSelection.resolve(night, systemDarkThemeSupported)
        }
    }

    val settingsRepository: SettingsRepository by lazy { SettingsRepository(app, appScope) }

    /** App-owned services the `:feature-agenda` module reads through its host port. */
    val agendaHost: com.rrajath.grove.agendafeature.host.AgendaHost by lazy {
        com.rrajath.grove.ui.agenda.AppAgendaHost(app)
    }

    /** The narrow clock port the agenda view model uses. */
    val agendaClock: com.rrajath.grove.agendafeature.host.AgendaClock by lazy {
        clockService.asAgendaClock()
    }

    val searchRepository: SearchRepository by lazy { SearchRepository(app) }

    val database: GroveDatabase by lazy { GroveDatabase.build(app) }

    /**
     * Days other notes already mention, for the shared planning-date picker in
     * `:org-editor-ui` (see [com.rrajath.grove.orgeditorui.ui.components.PlanningDatesHost]).
     * `distinctUntilChanged` on each Room source skips re-parsing every planned/
     * active timestamp when an unrelated column changed but these queries didn't.
     */
    fun plannedDates(): Flow<Set<LocalDate>> = combine(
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
    fun weekStart(): Flow<com.rrajath.grove.coremodel.settings.WeekStart> =
        settingsRepository.settings.map { it.weekStart }.distinctUntilChanged()

    /** Every `:ID:` Grove writes comes from here: checked against the index for vault uniqueness. */
    val orgIdAllocator: com.rrajath.grove.coreorg.org.OrgIdAllocator by lazy {
        com.rrajath.grove.coreorg.org.OrgIdAllocator(taken = { database.indexDao().orgIdTaken(it) })
    }

    /** Current TODO keyword config; parser consumers read this. */
    val keywords: StateFlow<OrgKeywords> by lazy {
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
     * [GroveApplication.onCreate] touches this so the DataStore read starts at
     * process start rather than on the first notification.
     */
    val notificationMarkColor: StateFlow<Int> by lazy {
        resolvedSettingsTheme
            .map { (s, theme) -> AppIconManager.markColor(s.syncAppIconWithTheme, theme) }
            .distinctUntilChanged()
            .stateIn(
                appScope,
                SharingStarted.Eagerly,
                AppIconManager.markColor(enabled = false, theme = ThemePreference.LIGHT),
            )
    }

    // ---- Vault -------------------------------------------------------------

    val vaultRoot: File get() = vaultGraph.vaultRoot
    val flareRoot: File get() = vaultGraph.flareRoot
    val tasksRoot: File get() = vaultGraph.tasksRoot
    val notesRoot: File get() = vaultGraph.notesRoot
    val checkinsRoot: File get() = vaultGraph.checkinsRoot
    val accountRoot: File get() = vaultGraph.accountRoot
    val notesDirRelative: String get() = vaultGraph.notesDirRelative
    internal val flareDirName: String get() = vaultGraph.flareDirName
    val vaultLocation: VaultLocation.Stored get() = vaultGraph.vaultLocation
    val vaultGate: VaultGate get() = vaultGraph.vaultGate
    internal val vaultWriteLock get() = vaultGraph.vaultWriteLock
    val fileStore: StateFlow<FileStore?> get() = vaultGraph.fileStore
    val checkinsStore: StateFlow<FileStore?> get() = vaultGraph.checkinsStore
    val accountStore: StateFlow<FileStore?> get() = vaultGraph.accountStore
    val vault: StateFlow<Vault?> get() = vaultGraph.vault

    // ---- Notes sync --------------------------------------------------------

    val notesEngine: Engine get() = syncGraph.notesEngine
    val notesSyncSettings: NotesSyncSettings get() = syncGraph.notesSyncSettings
    val notesSync: LanService get() = syncGraph.notesSync
    val notesConflictManager: RecoveryManager get() = syncGraph.notesConflictManager
    val syncManager: SyncManager get() = syncGraph.syncManager
    val fileIndexed: SharedFlow<String> get() = syncGraph.fileIndexed

    suspend fun collectVaultChanges() = syncGraph.collectVaultChanges()

    suspend fun collectWidgetRefreshRequests() = syncGraph.collectWidgetRefreshRequests()

    suspend fun reindexNow(
        fileName: String,
        text: String,
        parsed: OrgDocument? = null,
        written: FileEntry? = null,
    ) = syncGraph.reindexNow(fileName, text, parsed, written)

    // ---- Reminders ---------------------------------------------------------

    val reminderReconciler: ReminderReconciler get() = reminderGraph.reminderReconciler
    val exactAlarmAccessWatcher: ExactAlarmAccessWatcher get() = reminderGraph.exactAlarmAccessWatcher

    // ---- Attachments -------------------------------------------------------

    val attachmentCopyManager get() = attachmentGraph.attachmentCopyManager
    val attachConfigSource get() = attachmentGraph.attachConfigSource
    val attachmentStatusCache get() = attachmentGraph.attachmentStatusCache
    val attachmentStatusCacheInitialized: Boolean get() = attachmentGraph.attachmentStatusCacheInitialized
    val attachmentDisplay get() = attachmentGraph.attachmentDisplay
    val attachmentIo get() = attachmentGraph.attachmentIo
    val previewChipChecker get() = attachmentGraph.previewChipChecker
    fun attachmentLifecycle() = attachmentGraph.attachmentLifecycle()
    fun attachConfig() = attachmentGraph.attachConfig()
    fun string(id: Int, vararg args: Any): String = attachmentGraph.string(id, *args)
    suspend fun openAttachment(
        store: FileStore,
        path: String,
    ) = attachmentGraph.openAttachment(store, path)
    val attachmentFollow get() = attachmentGraph.attachmentFollow
    val attachDirMoves get() = attachmentGraph.attachDirMoves

    // ---- Clock -------------------------------------------------------------

    val runningClockRows: SharedFlow<List<RunningClockRow>> get() = clockGraph.runningClockRows
    val clockService: ClockService get() = clockGraph.clockService
    val clockSurfaces: ClockSurfaces get() = clockGraph.clockSurfaces

    // ---- Backup ------------------------------------------------------------

    val autoBackupWriter: SafBackupWriter get() = backupGraph.autoBackupWriter
    val backupCatalog: BackupCatalog get() = backupGraph.backupCatalog
    val autoBackupManager: AutoBackupManager get() = backupGraph.autoBackupManager
}
