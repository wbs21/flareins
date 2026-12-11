package com.rrajath.grove.startup

import com.rrajath.grove.GroveApplication
import com.rrajath.grove.StartupTasks
import com.rrajath.grove.reminders.ReminderClockInRefresh
import com.rrajath.grove.reminders.ReminderNotification
import kotlinx.coroutines.launch

/** Cold-start work that keeps reminders, clocks and the daily digest in step with the index. */
internal class ReminderStartup(private val app: GroveApplication) {

    fun start() {
        // Re-posts the clock notification on every app start the index shows an open clock.
        app.appScope.launch { app.clockSurfaces.follow() }
        refreshClockIns()
        reconcileOnStart()
        observeSettings()
    }

    /** Reminders still showing get the Clock in that matches the clocks now open. */
    private fun refreshClockIns() {
        app.appScope.launch {
            ReminderClockInRefresh(
                running = app.clockService.running,
                shownIds = { ReminderClockInRefresh.shownIds(app) },
                reminders = { app.database.reminderDao().all() },
                repost = { reminder, clocks ->
                    ReminderNotification.show(app, reminder, clocks, quiet = true)
                },
            ).follow()
        }
    }

    /**
     * App-start safety net: fire anything overdue that was missed while the
     * process was dead, and pick up reminders that were only waiting on a
     * permission grant. DB-only: doesn't need the vault to be ready.
     */
    private fun reconcileOnStart() {
        app.appScope.launch {
            app.reminderReconciler.onAppStart(
                app.database.indexDao().notebooks().mapTo(HashSet()) { it.fileName },
            )
            app.exactAlarmAccessWatcher.check()
        }
    }

    private fun observeSettings() {
        with(StartupTasks) {
            app.appScope.reconcileRemindersOnSettingsChange(
                app.settingsRepository, app.reminderReconciler, app.database, app.vault,
            )
            app.appScope.nudgeLedgerWidgetOnCosmeticChanges(app, app.settingsRepository)
            app.appScope.scheduleDigestOnSettingsChange(app, app.settingsRepository)
        }
    }
}
