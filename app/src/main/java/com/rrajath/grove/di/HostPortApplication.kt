package com.rrajath.grove.di

import android.app.Application
import android.content.Context
import android.content.Intent
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import com.rrajath.grove.attachlib.attach.AttachConfig
import com.rrajath.grove.attachlib.attach.AttachConfigSource
import com.rrajath.grove.attachlib.attach.AttachDirMoves
import com.rrajath.grove.attachlib.attach.AttachDisplaySettings
import com.rrajath.grove.attachlib.attach.AttachmentFollow
import com.rrajath.grove.attachlib.attach.AttachmentHost
import com.rrajath.grove.attachlib.attach.AttachmentImageLoader
import com.rrajath.grove.attachlib.attach.AttachmentLifecycle
import com.rrajath.grove.attachlib.attach.AttachmentStatusCache
import com.rrajath.grove.attachlib.attach.PreviewChipChecker
import com.rrajath.grove.clock.ClockService
import com.rrajath.grove.clock.ClockSurfaces
import com.rrajath.grove.coredata.data.GroveDatabase
import com.rrajath.grove.coredata.data.RunningClockRow
import com.rrajath.grove.coreorg.org.OrgKeywords
import com.rrajath.grove.coreorg.vault.FileStore
import com.rrajath.grove.coreorg.vault.Vault
import com.rrajath.grove.coreorg.vault.VaultGate
import com.rrajath.grove.coremodel.settings.ThemePreference
import com.rrajath.grove.orgeditorui.ui.components.PlanningDatesHost
import com.rrajath.grove.reminders.ExactAlarmAccessWatcher
import com.rrajath.grove.reminders.ReminderReconciler
import com.rrajath.grove.search.SearchRepository
import com.rrajath.grove.settings.SettingsRepository
import com.rrajath.grove.settings.backup.AutoBackupManager
import com.rrajath.grove.settings.backup.BackupCatalog
import com.rrajath.grove.settings.backup.SafBackupWriter
import com.rrajath.grove.sync.SyncManager
import com.rrajath.grove.taskeditor.port.TaskEditorAppPort
import com.rrajath.grove.vault.VaultLocation
import com.rrajath.grove.widgetfeature.widget.WidgetClockAction
import com.rrajath.grove.widgetfeature.widget.WidgetHost
import java.io.File
import java.time.LocalDate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * The Android-visible service surface of the application object.
 *
 * Modules only ever receive narrow host ports, and Android components in those
 * modules reach them by casting `applicationContext` to the port interface.
 * Those interfaces therefore have to be implemented by the real [Application]
 * subclass. Keeping the implementations here, on top of [AppGraph], leaves
 * [com.rrajath.grove.GroveApplication] as the thin process-lifecycle entry
 * point rather than a second service locator.
 *
 * [graph] is abstract because the concrete application owns the composition
 * root (and its `Context`); this class only adapts it to the host ports.
 */
abstract class HostPortApplication : Application(), SingletonImageLoader.Factory,
    AttachmentHost,
    PlanningDatesHost,
    TaskEditorAppPort,
    WidgetHost {

    /** The process-wide object graph, owned by the concrete application. */
    abstract val graph: AppGraph

    /** `:feature-widget`'s host port; the components cast the application to [WidgetHost]. */
    private val widgetHostDelegate: WidgetHost by lazy(LazyThreadSafetyMode.NONE) {
        com.rrajath.grove.ui.AppWidgetHost(this, graph)
    }

    // ---- WidgetHost ----

    override val settings get() = widgetHostDelegate.settings
    override val savedSearches get() = widgetHostDelegate.savedSearches
    override val runningClocks get() = widgetHostDelegate.runningClocks
    override val search get() = widgetHostDelegate.search
    override val plannedNotes get() = widgetHostDelegate.plannedNotes
    override suspend fun plannedNotesNow() = widgetHostDelegate.plannedNotesNow()
    override suspend fun markLedgerRowDone(
        fileName: String,
        lineIndex: Int,
        title: String?,
        planningKind: String?,
        activeDate: String?,
    ): com.rrajath.grove.widgetfeature.widget.LedgerDoneWrite? = widgetHostDelegate.markLedgerRowDone(
        fileName,
        lineIndex,
        title,
        planningKind,
        activeDate,
    )

    override fun mainIntent(): Intent = widgetHostDelegate.mainIntent()
    override fun mainIntent(uri: String): Intent = widgetHostDelegate.mainIntent(uri)
    override fun clockActionIntent(
        context: Context,
        action: WidgetClockAction,
        clock: com.rrajath.grove.coreorg.clock.RunningClock,
    ): Intent = widgetHostDelegate.clockActionIntent(context, action, clock)
    override fun displayStart(clock: com.rrajath.grove.coreorg.clock.RunningClock) = widgetHostDelegate.displayStart(clock)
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

    // ---- Graph lookups (kept as properties so existing call sites stay unchanged) ----

    override val appScope: CoroutineScope get() = graph.appScope
    val dispatchers get() = graph.dispatchers

    val vaultRoot: File get() = graph.vaultRoot
    val flareRoot: File get() = graph.flareRoot
    val tasksRoot: File get() = graph.tasksRoot
    val notesRoot: File get() = graph.notesRoot
    val checkinsRoot: File get() = graph.checkinsRoot
    val accountRoot: File get() = graph.accountRoot
    val notesDirRelative: String get() = graph.notesDirRelative
    val vaultLocation: VaultLocation.Stored get() = graph.vaultLocation

    val notesEngine: com.flareins.engine.Engine get() = graph.notesEngine
    val notesSyncSettings: com.flareins.app.data.NotesSyncSettings get() = graph.notesSyncSettings
    val vaultGate: VaultGate get() = graph.vaultGate
    val notesSync: com.flareins.app.lan.LanService get() = graph.notesSync
    val notesConflictManager: com.flareins.app.data.RecoveryManager get() = graph.notesConflictManager

    val settingsRepository: SettingsRepository get() = graph.settingsRepository
    val agendaHost: com.rrajath.grove.agendafeature.host.AgendaHost get() = graph.agendaHost
    val agendaClock: com.rrajath.grove.agendafeature.host.AgendaClock get() = graph.agendaClock
    val searchRepository: SearchRepository get() = graph.searchRepository
    val autoBackupWriter: SafBackupWriter get() = graph.autoBackupWriter
    val backupCatalog: BackupCatalog get() = graph.backupCatalog
    val autoBackupManager: AutoBackupManager get() = graph.autoBackupManager
    val database: GroveDatabase get() = graph.database
    val orgIdAllocator: com.rrajath.grove.coreorg.org.OrgIdAllocator get() = graph.orgIdAllocator
    val notificationMarkColor: StateFlow<Int> get() = graph.notificationMarkColor
    val reminderReconciler: ReminderReconciler get() = graph.reminderReconciler
    val exactAlarmAccessWatcher: ExactAlarmAccessWatcher get() = graph.exactAlarmAccessWatcher
    val syncManager: SyncManager get() = graph.syncManager

    override val fileStore: StateFlow<FileStore?> get() = graph.fileStore
    val checkinsStore: StateFlow<FileStore?> get() = graph.checkinsStore
    val accountStore: StateFlow<FileStore?> get() = graph.accountStore
    override val vault: StateFlow<Vault?> get() = graph.vault

    val attachmentCopyManager get() = graph.attachmentCopyManager
    val attachDirMoves: AttachDirMoves get() = graph.attachDirMoves
    val runningClockRows: SharedFlow<List<RunningClockRow>> get() = graph.runningClockRows
    val clockService: ClockService get() = graph.clockService
    val clockSurfaces: ClockSurfaces get() = graph.clockSurfaces
    val fileIndexed: SharedFlow<String> get() = graph.fileIndexed

    suspend fun reindexNow(
        fileName: String,
        text: String,
        parsed: com.rrajath.grove.coreorg.org.OrgDocument? = null,
        written: com.rrajath.grove.coreorg.vault.FileEntry? = null,
    ) = graph.reindexNow(fileName, text, parsed, written)

    // ---- PlanningDatesHost ----

    override val systemNightMode: MutableStateFlow<Boolean> get() = graph.systemNightMode
    val resolvedSettingsTheme: Flow<Pair<com.rrajath.grove.coremodel.settings.GroveSettings, ThemePreference>>
        get() = graph.resolvedSettingsTheme

    override fun plannedDates(): Flow<Set<LocalDate>> = graph.plannedDates()
    override fun weekStart(): Flow<com.rrajath.grove.coremodel.settings.WeekStart> = graph.weekStart()

    override val keywords: StateFlow<OrgKeywords> get() = graph.keywords

    // ---- AttachmentHost ----

    override val attachConfigSource: AttachConfigSource get() = graph.attachConfigSource
    override val attachmentStatusCache: AttachmentStatusCache get() = graph.attachmentStatusCache
    override val attachmentDisplay: StateFlow<AttachDisplaySettings?> get() = graph.attachmentDisplay
    override val attachmentIo get() = graph.attachmentIo
    override val previewChipChecker: PreviewChipChecker get() = graph.previewChipChecker
    override fun attachmentLifecycle(): AttachmentLifecycle? = graph.attachmentLifecycle()
    override fun attachConfig(): AttachConfig = graph.attachConfig()
    override fun string(id: Int, vararg args: Any): String = graph.string(id, *args)
    override suspend fun openAttachment(store: FileStore, path: String) = graph.openAttachment(store, path)
    override val attachmentFollow: AttachmentFollow get() = graph.attachmentFollow
}
