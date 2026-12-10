package com.rrajath.grove.coremodel.settings

import androidx.annotation.StringRes
import com.rrajath.grove.coremodel.R

/**
 * First column of every month calendar (Settings § Agenda "Start of week").
 * [SYSTEM] follows the device region, so it can resolve to a day other than
 * Sunday or Monday (e.g. Saturday). Display only: org repeaters, ISO week
 * datetrees and the "next week" shorthand never read it.
 */
enum class WeekStart(val storageKey: String, @StringRes val labelRes: Int) {
    SYSTEM("system", R.string.settings_week_start_system),
    SUNDAY("sunday", R.string.settings_week_start_sunday),
    MONDAY("monday", R.string.settings_week_start_monday);

    /** The concrete first day, given the device region's own first day for [SYSTEM]. */
    fun resolve(systemFirstDay: java.time.DayOfWeek): java.time.DayOfWeek = when (this) {
        SYSTEM -> systemFirstDay
        SUNDAY -> java.time.DayOfWeek.SUNDAY
        MONDAY -> java.time.DayOfWeek.MONDAY
    }

    companion object {
        fun fromStorage(value: String?): WeekStart =
            entries.firstOrNull { it.storageKey == value } ?: SYSTEM

        /** Blank cells before day 1 of a month whose 1st falls on [firstOfMonth]. */
        fun leadingBlanks(firstOfMonth: java.time.DayOfWeek, firstDay: java.time.DayOfWeek): Int =
            (firstOfMonth.value - firstDay.value + 7) % 7

        /** The seven weekdays in column order, starting at [firstDay]. */
        fun weekdays(firstDay: java.time.DayOfWeek): List<java.time.DayOfWeek> =
            List(7) { firstDay.plus(it.toLong()) }
    }
}

