package com.rrajath.grove.di

import com.rrajath.grove.clock.ClockService
import com.rrajath.grove.clock.ClockSurfaces
import com.rrajath.grove.clock.PrefsClockStartStore
import com.rrajath.grove.clock.toRunningClocks
import com.rrajath.grove.coredata.data.RunningClockRow
import com.rrajath.grove.coreorg.clock.ClockStartSeconds
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Running-clock state shared by the clock service, notification/surfaces and
 * clock widgets. One Room observer is shared so an index write re-runs the
 * query once, not once per collector.
 */
internal class ClockGraph(private val root: AppGraph) {

    private val app get() = root.app

    /**
     * The index's open-clock rows, one Room observer shared by [clockService],
     * [clockSurfaces] and live Clock widgets, so each index write re-runs the
     * query once rather than once per collector. Decisions read the DAO fresh.
     */
    val runningClockRows: SharedFlow<List<RunningClockRow>> by lazy {
        root.database.indexDao().runningClocks().shareIn(root.appScope, SharingStarted.WhileSubscribed(), replay = 1)
    }

    /** The one running clock (see `clock` package); every clock edit goes through it. */
    val clockService: ClockService by lazy {
        ClockService(
            vault = root.vault,
            runningRows = runningClockRows,
            readRunningRows = { root.database.indexDao().runningClocks().first() },
            settings = root.settingsRepository,
            reindex = { fileName, text, doc, written ->
                // Straight into Room, so the notification and widget follow even
                // before the sync engine attaches. One parse per write: a queued
                // syncManager.requestReindex would index the same text again, so
                // only its agenda-widget nudge is kept.
                root.reindexNow(fileName, text, parsed = doc, written = written)
                root.syncGraph.widgetRefreshRequests.tryEmit(Unit)
            },
            scope = root.appScope,
            startSeconds = ClockStartSeconds(PrefsClockStartStore(app)),
        )
    }

    /** The clock notification and widget, following the index's open clocks (see `clock` package). */
    val clockSurfaces: ClockSurfaces by lazy {
        ClockSurfaces(
            running = runningClockRows.map { rows -> rows.toRunningClocks() },
            notificationEnabled = root.settingsRepository.settings.map { it.clockNotification },
            openDoc = { fileName ->
                val v = root.vault.value ?: withTimeoutOrNull(5_000) { root.vault.filterNotNull().first() }
                v?.open(fileName)
            },
            renderer = ClockSurfaces.androidRenderer(app),
        )
    }
}
