package com.rrajath.grove

import android.content.Context
import androidx.glance.appwidget.updateAll
import com.rrajath.grove.coredata.data.GroveDatabase
import com.rrajath.grove.coreorg.org.DateLocales
import com.rrajath.grove.coreorg.vault.FileStore
import com.rrajath.grove.coreorg.vault.Vault
import com.rrajath.grove.coremodel.settings.ReminderLeadTime
import com.rrajath.grove.reminders.ReminderDigestScheduler
import com.rrajath.grove.reminders.ReminderReconciler
import com.rrajath.grove.settings.SettingsRepository
import com.rrajath.grove.widgetfeature.widget.LedgerWidget
import java.time.LocalTime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Fire-and-forget startup collectors that used to sit inline in
 * [GroveApplication.onCreate]. Each takes exactly the collaborators it needs,
 * so the composition root stays a wiring list and these can be reasoned about
 * (and eventually tested) on their own.
 */
internal object StartupTasks {

    /**
     * Import the retired `.orgzlyignore` file into the `ignoreList` setting
     * exactly once per install, then mark the check done. The legacy file is
     * left on disk untouched.
     */
    fun CoroutineScope.importLegacyIgnoreListOnce(
        fileStore: StateFlow<FileStore?>,
        settingsRepository: SettingsRepository,
        legacyFileName: String,
    ) = launch {
        val store = fileStore.filterNotNull().first()
        val settings = settingsRepository.settings.first()
        if (settings.ignoreListImportCheckDone) return@launch
        val legacyText = runCatching { store.read(legacyFileName) }.getOrNull()
        val imported = legacyText
            ?.lineSequence()
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() && !it.startsWith("#") && !it.startsWith("!") }
            ?.toList()
            ?: emptyList()
        // Always write both flags explicitly (not just on the true branch) so
        // this corrects any stale value left over from a prior buggy run. This
        // block only ever runs once per install, so it's the one chance to make
        // the persisted flags authoritative.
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

    /** Reader-facing dates follow the chosen org/UI locale or the device locale. */
    fun CoroutineScope.collectDateLocaleOverrides(settingsRepository: SettingsRepository) = launch {
        settingsRepository.settings.collect { s ->
            DateLocales.orgOverride = s.orgDateLocale.toLocaleOverride()
            DateLocales.uiOverride = s.uiDateLocale.toLocaleOverride()
        }
    }

    /**
     * Reconcile every already-indexed notebook when a reminder-affecting setting
     * changes: turning reminders off cancels immediately, and turning them back
     * on (or changing time/lead/untimed) re-scans all notebooks.
     */
    fun CoroutineScope.reconcileRemindersOnSettingsChange(
        settingsRepository: SettingsRepository,
        reminderReconciler: ReminderReconciler,
        database: GroveDatabase,
        vault: StateFlow<Vault?>,
    ) = launch {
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
                    val openVault = vault.value ?: return@collect
                    val documents = database.indexDao().notebooks()
                        .mapNotNull { nb -> openVault.open(nb.fileName)?.let { nb.fileName to it } }
                        .toMap()
                    reminderReconciler.reconcileAll(documents, defaultTime, enabled, leadTime, notifyUntimed)
                }
            }
    }

    /** The ledger widget redraws on cosmetic changes instead of waiting for a sync. */
    fun CoroutineScope.nudgeLedgerWidgetOnCosmeticChanges(
        context: Context,
        settingsRepository: SettingsRepository,
    ) = launch {
        settingsRepository.settings
            .map { Triple(it.agendaWidgetTransparency, it.agendaWidgetDaysAhead, it.uiDateLocale) }
            .distinctUntilChanged()
            .drop(1)
            .collect { LedgerWidget().updateAll(context) }
    }

    /**
     * The daily digest is one alarm independent of per-heading reminders. No
     * `drop(1)`: the first emission on cold start must re-arm it too, because
     * AlarmManager alarms do not survive a process being killed.
     */
    fun CoroutineScope.scheduleDigestOnSettingsChange(
        context: Context,
        settingsRepository: SettingsRepository,
    ) = launch {
        settingsRepository.settings
            .map { Triple(it.remindersEnabled, it.morningBriefEnabled, it.defaultReminderTime) }
            .distinctUntilChanged()
            .collect { (remindersEnabled, morningBriefEnabled, defaultTime) ->
                if (remindersEnabled && morningBriefEnabled) {
                    ReminderDigestScheduler.scheduleNext(context, defaultTime)
                } else {
                    ReminderDigestScheduler.cancel(context)
                }
            }
    }
}

/** The settings whose change forces a full re-scan of every notebook's reminders. */
internal data class ReminderReconcileKeys(
    val enabled: Boolean,
    val defaultTime: LocalTime,
    val leadTime: ReminderLeadTime,
    val notifyUntimed: Boolean,
)
