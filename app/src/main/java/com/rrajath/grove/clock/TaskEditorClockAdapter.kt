package com.rrajath.grove.clock

import com.rrajath.grove.coreorg.org.OrgDocument
import com.rrajath.grove.taskeditor.port.TaskEditorClock
import com.rrajath.grove.coremodel.clock.ClockFix
import com.rrajath.grove.coremodel.clock.ClockId
import com.rrajath.grove.coremodel.clock.ClockResult
import com.rrajath.grove.coremodel.clock.RunningClock

/**
 * Narrows [ClockService] to the surface `:task-editor`'s view models use.
 *
 * The delegate calls keep [ClockService]'s own `now()` defaults (and so a
 * test's injected clock), which is why they don't forward an explicit `at`.
 */
class TaskEditorClockAdapter(private val service: ClockService) : TaskEditorClock {

    override val writes = service.writes

    override suspend fun clockIn(
        fileName: String,
        lineIndex: Int,
        base: OrgDocument?,
        fixes: Map<ClockId, ClockFix>,
        switchConfirmed: Boolean,
    ): ClockResult = service.clockIn(fileName, lineIndex, base, fixes, switchConfirmed)

    override suspend fun clockOut(clock: RunningClock, base: OrgDocument?): ClockResult =
        service.clockOut(clock, base = base)

    override suspend fun cancel(clock: RunningClock, base: OrgDocument?): ClockResult =
        service.cancel(clock, base = base)

    override suspend fun clockInBuffer(
        fileName: String?,
        buffer: OrgDocument,
        lineIndex: Int,
        fixes: Map<ClockId, ClockFix>,
        switchConfirmed: Boolean,
    ): ClockResult = service.clockInBuffer(fileName, buffer, lineIndex, fixes, switchConfirmed)

    override suspend fun clockOutBuffer(buffer: OrgDocument, lineIndex: Int): String? =
        service.clockOutBuffer(buffer, lineIndex)

    override fun cancelBuffer(buffer: OrgDocument, lineIndex: Int): String? =
        service.cancelBuffer(buffer, lineIndex)
}

/** The port view of a [ClockService], for the editor view models. */
fun ClockService.asTaskEditorClock(): TaskEditorClock = TaskEditorClockAdapter(this)
