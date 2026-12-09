package com.rrajath.grove.orgeditorui.ui.components

import androidx.compose.runtime.staticCompositionLocalOf
import com.rrajath.grove.coremodel.settings.WeekStart
import java.time.LocalDate
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

/**
 * The app-owned [PlanningDatesHost] for the current composition. `:app`
 * provides its `GroveApplication` at every root that can render the planning
 * calendars.
 *
 * The default is a no-op host, the same behavior as the old
 * `applicationContext as? PlanningDatesHost` returning null in previews and
 * other host-less compositions: no days are marked and the week start falls
 * back to [WeekStart.SYSTEM].
 */
val LocalPlanningDatesHost = staticCompositionLocalOf<PlanningDatesHost> { NoPlanningDatesHost }

private object NoPlanningDatesHost : PlanningDatesHost {
    override fun plannedDates(): Flow<Set<LocalDate>> = emptyFlow()

    override fun weekStart(): Flow<WeekStart> = emptyFlow()
}
