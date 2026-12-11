package com.rrajath.grove.startup

import android.util.Log
import com.rrajath.grove.GroveApplication
import com.rrajath.grove.StartupTasks
import com.rrajath.grove.notes.NotesSyncScheduler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Cold-start work for the notes index and the full-vault LAN sync.
 *
 * The important invariant lives in [attachSyncWhenReady]: `SyncManager.attach`
 * may only run after the TODO-keyword flow has left its `DEFAULT` seed,
 * otherwise every notebook is indexed with the wrong `keyword`/`isDone`.
 */
internal class NotesStartup(private val app: GroveApplication) {

    fun start() {
        reconcileIndex()
        configureScheduler()
        importLegacyIgnoreList()
        attachSyncWhenReady()
        resyncOnKeywordChange()
        schedulePeriodicSync()
    }

    /** Rebuildable cache: never blocks the task/agenda path. */
    private fun reconcileIndex() {
        app.appScope.launch(Dispatchers.IO) {
            runCatching { app.notesEngine.reconcile() }
        }
    }

    private fun configureScheduler() {
        NotesSyncScheduler.configure(app, app.notesSyncSettings.lanBackgroundSyncEnabled)
        // Discovery still only starts when the sync screen opens.
        app.appScope.launch(Dispatchers.IO) {
            if (app.notesSyncSettings.autoConnectEnabled) {
                runCatching { app.notesSync.resumeLastSession() }
            }
        }
    }

    private fun importLegacyIgnoreList() {
        with(StartupTasks) {
            app.appScope.importLegacyIgnoreListOnce(
                app.fileStore,
                app.settingsRepository,
                StartupCoordinator.LEGACY_IGNORE_FILE_NAME,
            )
        }
    }

    /**
     * Attach the store to sync only once keywords are known.
     *
     * A readiness timeout is treated as "not ready yet": log, back off and
     * retry. Proceeding on timeout would silently bake `OrgKeywords.DEFAULT`
     * into the Room index for users with custom TODO keywords.
     */
    private fun attachSyncWhenReady() {
        app.appScope.launch {
            while (true) {
                val settings = app.settingsRepository.settings.first()
                val ready = KeywordReadinessGate(app.keywords).await(settings.todoKeywords)
                if (ready == null) {
                    Log.w(TAG, "TODO keywords not ready; deferring sync attach")
                    delay(READINESS_RETRY_DELAY_MILLIS)
                    continue
                }
                app.fileStore.collect { store -> app.syncManager.attach(store) }
                return@launch
            }
        }
    }

    /**
     * Keyword config changes how files parse; rebuild the index.
     *
     * Reads settings directly (not `keywords`): that flow is eagerly seeded with
     * `OrgKeywords.DEFAULT`, so its first real emission is a second distinct
     * value that `drop(1)` would not catch.
     */
    private fun resyncOnKeywordChange() {
        app.appScope.launch {
            app.settingsRepository.settings
                .map { it.todoKeywords }
                .distinctUntilChanged()
                .drop(1)
                .collect { app.syncManager.clearAndResync("keyword config changed") }
        }
    }

    private fun schedulePeriodicSync() {
        app.appScope.launch {
            app.settingsRepository.settings
                .map { it.syncMode to it.periodicSyncMinutes }
                .distinctUntilChanged()
                .collect { (mode, minutes) -> app.syncManager.schedulePeriodic(mode, minutes) }
        }
    }

    private companion object {
        // i18n: log/coroutine tag, never translated
        const val TAG = "GroveStartup"
        const val READINESS_RETRY_DELAY_MILLIS = 2_000L
    }
}
