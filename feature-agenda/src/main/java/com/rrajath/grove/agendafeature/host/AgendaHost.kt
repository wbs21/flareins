package com.rrajath.grove.agendafeature.host

import com.rrajath.grove.attachlib.attach.AttachmentFollow
import com.rrajath.grove.coredata.data.GroveDatabase
import com.rrajath.grove.coremodel.AppDispatchers
import com.rrajath.grove.coremodel.clock.ClockFix
import com.rrajath.grove.coremodel.clock.ClockId
import com.rrajath.grove.coremodel.clock.ClockResult
import com.rrajath.grove.coremodel.clock.RunningClock
import com.rrajath.grove.coremodel.settings.AgendaGrouping
import com.rrajath.grove.coremodel.settings.AgendaStateFilter
import com.rrajath.grove.coremodel.settings.SettingsSource
import com.rrajath.grove.coremodel.sync.SyncTrigger
import com.rrajath.grove.coreorg.org.OrgKeywords
import com.rrajath.grove.coreorg.vault.Vault
import kotlinx.coroutines.flow.StateFlow

/**
 * The settings the Agenda reads and the handful of levers it writes. `:app`'s
 * `SettingsRepository` implements it directly; the module only sees this narrow
 * surface instead of the app-only repository.
 */
interface AgendaSettings : SettingsSource {
    suspend fun setAgendaGroupingToday(grouping: AgendaGrouping)
    suspend fun setAgendaGroupingUpcoming(grouping: AgendaGrouping)
    suspend fun setAgendaStateFilterToday(filter: AgendaStateFilter)
    suspend fun setAgendaStateFilterUpcoming(filter: AgendaStateFilter)
    suspend fun setAgendaShowTags(show: Boolean)
    suspend fun setAgendaShowFile(show: Boolean)
    suspend fun setAgendaShowTimestamps(show: Boolean)
}

/**
 * The clock operations the Agenda row uses. `:app`'s `ClockService` backs this
 * through a thin adapter; the module never sees `ClockService` itself.
 */
interface AgendaClock {
    /** Open clocks, newest start first (see `ClockService.running`). */
    val running: StateFlow<List<RunningClock>>

    /** Open clocks read from the index now, for a decision made after a cold start. */
    suspend fun openClocks(): List<RunningClock>

    suspend fun clockIn(
        fileName: String,
        lineIndex: Int,
        fixes: Map<ClockId, ClockFix> = emptyMap(),
        switchConfirmed: Boolean = false,
    ): ClockResult

    suspend fun clockOut(clock: RunningClock): ClockResult
}

/**
 * App-owned services the Agenda feature reads. `:app` implements this over
 * `GroveApplication`; nothing in this module reads the application itself.
 */
interface AgendaHost {
    val settings: AgendaSettings
    val keywords: StateFlow<OrgKeywords>
    val database: GroveDatabase
    val vault: StateFlow<Vault?>
    val sync: SyncTrigger
    val dispatchers: AppDispatchers
    val clock: AgendaClock
    val attachFollow: AttachmentFollow
}
