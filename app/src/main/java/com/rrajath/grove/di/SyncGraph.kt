package com.rrajath.grove.di

import androidx.glance.appwidget.updateAll
import com.flareins.app.data.NotesSyncSettings
import com.flareins.app.data.RecoveryManager
import com.flareins.app.lan.LanService
import com.flareins.engine.Engine
import com.flareins.record.FlareRecordMerger
import com.rrajath.grove.R
import com.rrajath.grove.coredata.data.RoomNoteIndex
import com.rrajath.grove.coredata.data.RunningClockRow
import com.rrajath.grove.coreorg.org.OrgDocument
import com.rrajath.grove.coreorg.vault.FileEntry
import com.rrajath.grove.coreorg.vault.VaultChange
import com.rrajath.grove.notes.BuiltInNotes
import com.rrajath.grove.sync.SyncManager
import com.rrajath.grove.vault.SafNoteVaultBackend
import com.rrajath.grove.widgetfeature.widget.LedgerWidget
import java.io.File
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch

/**
 * Notes engine, LAN sync, Room reindexing and the vault-change fan-out.
 *
 * The engine and LAN service are rooted at the whole Obsidian vault and share
 * the task vault's write gate, so editor saves and sync passes cannot
 * interleave. [collectVaultChanges] is the single consumer of
 * [com.rrajath.grove.coreorg.vault.VaultGate.changes]: a synced peer triggers a
 * full reindex and widget refresh; local writes only nudge widgets.
 */
internal class SyncGraph(private val root: AppGraph) {

    private val app get() = root.app

    /**
     * Markdown note engine rooted at the whole Obsidian vault, so the phone can
     * browse and edit every folder, not just FlareIns' notes. The index lives
     * outside the vault: it is a rebuildable cache, never the source of truth.
     * Created lazily on first use; the shipped Obsidian guide is seeded under
     * `FlareIns/notes/` once in the background.
     */
    val notesEngine: Engine by lazy {
        val safRoot = root.vaultLocation.root
        Engine(
            vaultRoot = root.vaultRoot,
            indexFile = File(app.filesDir, "flareins/index/notes.sqlite"),
            deviceName = app.getString(R.string.app_name),
            backend = if (safRoot != null) {
                SafNoteVaultBackend(app, safRoot)
            } else {
                null
            },
            recoveryRoot = if (safRoot != null) {
                File(app.filesDir, "flareins/recovery")
            } else {
                null
            },
            writeGate = root.vaultWriteLock,
        ).also { engine ->
            root.appScope.launch {
                BuiltInNotes.ensureGuide(app, engine, root.notesDirRelative)
            }
        }
    }

    /** Full-vault LAN sync state; deliberately separate from Bloom's task settings. */
    val notesSyncSettings: NotesSyncSettings by lazy { NotesSyncSettings(app) }

    /**
     * LAN synchronization driven by the notes engine, which is rooted at the
     * whole vault. Generic files use file-level conflict handling; Flare's
     * task/check-in/account libraries go through [FlareRecordMerger] first.
     */
    val notesSync: LanService by lazy {
        LanService(
            context = app,
            engineProvider = { notesEngine },
            settings = notesSyncSettings,
            vaultGate = root.vaultWriteLock,
            persistenceScope = root.appScope,
            recordMerger = FlareRecordMerger(
                root.flareDirName,
                engineProvider = { notesEngine },
            ),
            onVaultSynced = { summary ->
                root.vaultGate.publish(
                    VaultChange.Synced(
                        uploaded = summary.uploaded,
                        downloaded = summary.downloaded,
                        deleted = summary.deleted,
                    ),
                )
            },
        )
    }

    /** Conflict resolution for file-level sync (keep local / remote / both). */
    val notesConflictManager: RecoveryManager by lazy {
        RecoveryManager(
            context = app,
            engineProvider = { notesEngine },
            onConflictsChanged = { notesSync.refreshConflicts() },
            onConflictResolved = { meta -> notesSync.broadcastResolution(meta) },
            onConflictRemoteContent = { record ->
                notesSync.fetchConflictContent(record.path, record.remoteHash)
            },
            nodeId = { notesSyncSettings.lanClientId },
            vaultGate = root.vaultWriteLock,
        )
    }

    // Coalesces bursts of onSyncCompleted calls (e.g. a run of outline swipes,
    // each now a single-file reindex per PERFORMANCE_AUDIT_2026-09-16 D2) into
    // at most one widget IPC push per second (D3), instead of one per edit.
    internal val widgetRefreshRequests =
        MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    val syncManager: SyncManager by lazy {
        SyncManager(
            app, root.appScope, root.database,
            keywords = { root.keywords.value },
            onNotebookIndexed = ::onFileIndexed,
            onSyncCompleted = { result ->
                // Only prune on a real directory-diffed pass that actually saw a
                // removal: a null result means the sync failed (or was a targeted
                // single-file reindex), and an empty/stale notebook list there
                // would wrongly cancel live reminders.
                if (result != null && result.removed.isNotEmpty()) {
                    root.reminderReconciler.pruneRemovedFiles(
                        root.database.indexDao().notebooks().mapTo(HashSet()) { it.fileName },
                    )
                }
                // catchUpOverdue reconciles day-boundary rollover, not per-edit
                // state — reconcileFileReminders (onNotebookIndexed above)
                // already re-derives the touched file's own reminders on every
                // pass, reindex included. Only worth paying for on a full sync
                // that actually pulled something new.
                if (result != null && result.pulled.isNotEmpty()) {
                    root.reminderReconciler.catchUpOverdue()
                }
                widgetRefreshRequests.tryEmit(Unit)
            },
            withVaultWriteLock = { block -> root.vaultGate.withWriteLock(block) },
        )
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

    /**
     * The single consumer of vault change events. Local writers reindex their
     * own file at the write site; a [VaultChange.Synced] means the peer
     * changed files through the notes engine, so Bloom's Room index, reminders
     * and widgets have to catch up from disk. `syncNow` takes the same vault
     * lock as the sync that produced the event, so it runs after the sync has
     * released it.
     */
    suspend fun collectVaultChanges() {
        root.vaultGate.changes.collect { change ->
            when (change) {
                is VaultChange.Synced -> {
                    runCatching { syncManager.syncNow("vault synced") }
                        .onFailure { android.util.Log.w("GroveSync", "post-sync reindex failed", it) }
                    widgetRefreshRequests.tryEmit(Unit)
                }
                // Local writes are indexed by the write path itself; the gate
                // still gives every writer one place to nudge surfaces that
                // must not depend on which ViewModel performed the write.
                is VaultChange.Created, is VaultChange.Updated, is VaultChange.Deleted ->
                    widgetRefreshRequests.tryEmit(Unit)
            }
        }
    }

    private suspend fun onFileIndexed(fileName: String, doc: OrgDocument) {
        root.reminderGraph.reconcileFileReminders(fileName, doc)
        fileIndexedEvents.tryEmit(fileName)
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
    suspend fun collectWidgetRefreshRequests() {
        widgetRefreshRequests.debounce(1_000).collect {
            LedgerWidget().updateAll(app)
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
        written: FileEntry? = null,
    ) {
        // Non-.org files (an `agenda.org_archive` archive target) stay out of the index, like a full sync.
        if (!fileName.endsWith(".org")) return
        val store = root.fileStore.value
            ?: return run { android.util.Log.w("GroveWidget", "reindexNow: fileStore null for $fileName") }
        val stat = written ?: store.stat(fileName)
            ?: return run { android.util.Log.w("GroveWidget", "reindexNow: stat null for $fileName") }
        // stat's name is the real spelling on a case-insensitive store.
        val conflictFileName = root.database.indexDao().conflictFileNameFor(stat.name)
        RoomNoteIndex(
            root.database,
            keywords = { root.keywords.value },
            onIndexed = ::onFileIndexed,
        ).indexNotebook(
            fileName = stat.name,
            revision = "${stat.lastModified}:${stat.size}",
            text = text,
            lastModified = stat.lastModified,
            conflictFileName = conflictFileName,
            parsed = parsed,
        )
    }
}
