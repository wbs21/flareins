package com.rrajath.grove.orgeditorui.ui.components

import com.rrajath.grove.coremodel.settings.WeekStart
import java.time.LocalDate
import kotlinx.coroutines.flow.Flow

/**
 * The app-owned query behind the planning-date calendars: every other note's
 * SCHEDULED/DEADLINE/active day, so the picker can mark days that already have
 * something on them (mirrors Emacs org-mode's scheduling calendar).
 *
 * Implemented by `:app` (see `GroveApplication`) so this shared toolkit does not
 * depend on Room or the app's database. Returning an empty flow (the default
 * when no host is present, e.g. previews) simply draws a clean calendar.
 */
interface PlanningDatesHost {
    /** A flow of every day mentioned by another note's planning timestamps. */
    fun plannedDates(): Flow<Set<LocalDate>>

    /** The user's Settings § Agenda "Start of week" choice. */
    fun weekStart(): Flow<WeekStart>
}
