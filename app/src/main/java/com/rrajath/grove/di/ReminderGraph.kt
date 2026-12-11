package com.rrajath.grove.di

import com.rrajath.grove.coreorg.org.OrgDocument
import com.rrajath.grove.reminders.AlarmScheduler
import com.rrajath.grove.reminders.ExactAlarmAccessWatcher
import com.rrajath.grove.reminders.ReminderDigestScheduler
import com.rrajath.grove.reminders.ReminderReconciler
import kotlinx.coroutines.flow.first

/**
 * Reminder/clock-in recalculation singletons. The reconciler is fed by the
 * sync graph after every full pass or single-file reindex; the exact-alarm
 * watcher re-arms both the reconciler and the morning digest.
 */
internal class ReminderGraph(private val root: AppGraph) {

    private val app get() = root.app

    val reminderReconciler: ReminderReconciler by lazy {
        ReminderReconciler(app, root.database.reminderDao())
    }

    val exactAlarmAccessWatcher: ExactAlarmAccessWatcher by lazy {
        ExactAlarmAccessWatcher(
            canScheduleExact = { AlarmScheduler.canScheduleExactAlarms(app) },
            lastKnown = { root.settingsRepository.settings.first().exactAlarmAccessLastKnown },
            storeLastKnown = { root.settingsRepository.setExactAlarmAccessLastKnown(it) },
            rearm = {
                reminderReconciler.rearmFuture()
                val settings = root.settingsRepository.settings.first()
                if (settings.remindersEnabled && settings.morningBriefEnabled) {
                    ReminderDigestScheduler.scheduleNext(app, settings.defaultReminderTime)
                }
            },
        )
    }

    /** Re-derives one file's reminders after it was written and reindexed. */
    suspend fun reconcileFileReminders(fileName: String, doc: OrgDocument) {
        val settings = root.settingsRepository.settings.first()
        reminderReconciler.reconcileFile(
            fileName, doc, settings.defaultReminderTime, settings.remindersEnabled,
            settings.reminderLeadTime, settings.notifyUntimedTasks,
        )
    }
}
