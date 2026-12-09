package com.rrajath.grove.clock

import java.time.LocalDateTime

/**
 * Which open clock: its file and its start stamp. [ClockService] re-finds the
 * open `CLOCK:` line by these, so a clock survives lines shifting above it, and
 * an external edit that closed it is noticed instead of overwritten.
 * [occurrence] tells apart open clocks of one file that share a stamp (hand
 * written, or copied): it is the clock's place among them in file order.
 */
data class ClockId(val fileName: String, val start: LocalDateTime, val occurrence: Int = 0)

/**
 * A heading with an open clock, as the index last saw it: [id] says which
 * clock, the rest is for display. [lineIndex] is only a hint for finding the
 * heading again; the clock is matched by [id].
 */
data class RunningClock(
    val id: ClockId,
    val lineIndex: Int,
    val title: String,
    val keyword: String?,
) {
    val fileName: String get() = id.fileName
    val start: LocalDateTime get() = id.start
}


/** What the user picked for an open clock in the resolve dialog. */
sealed interface ClockFix {
    /** Close it at [at] (`org-resolve-clocks`' keep / keep-until). */
    data class OutAt(val at: LocalDateTime) : ClockFix

    /** Delete it (`C`). */
    data object Cancel : ClockFix

    /** Leave it open, dangling, next to the new clock. */
    data object Keep : ClockFix
}

