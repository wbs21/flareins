package com.rrajath.grove.clock

import com.rrajath.grove.agendafeature.host.AgendaClock
import com.rrajath.grove.coremodel.clock.ClockFix
import com.rrajath.grove.coremodel.clock.ClockId
import com.rrajath.grove.coremodel.clock.ClockResult
import com.rrajath.grove.coremodel.clock.RunningClock

/**
 * Narrows [ClockService] to the surface `:feature-agenda`'s view model uses.
 *
 * The delegate calls keep [ClockService]'s own `now()` defaults (and so a test's
 * injected clock), which is why they don't forward an explicit `at`.
 */
class AgendaClockAdapter(private val service: ClockService) : AgendaClock {

    override val running = service.running

    override suspend fun openClocks(): List<RunningClock> = service.openClocks()

    override suspend fun clockIn(
        fileName: String,
        lineIndex: Int,
        fixes: Map<ClockId, ClockFix>,
        switchConfirmed: Boolean,
    ): ClockResult = service.clockIn(fileName, lineIndex, fixes = fixes, switchConfirmed = switchConfirmed)

    override suspend fun clockOut(clock: RunningClock): ClockResult = service.clockOut(clock)
}

/** The port view of a [ClockService], for the agenda view model. */
fun ClockService.asAgendaClock(): AgendaClock = AgendaClockAdapter(this)
