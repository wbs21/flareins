package com.rrajath.grove.coremodel.clock

import com.rrajath.grove.coreorg.org.OrgDocument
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


/**
 * One file a clock action rewrote: [before] is what an undo writes back, [doc]
 * the parse of [after]. [revisionBefore] / [revisionAfter] are the file's
 * [Vault.revision] around the save, so an editor holding a buffer of this file
 * can tell the write landed on the version it loaded (see [ClockService.writes]).
 */
data class FileWrite(
    val fileName: String,
    val before: String,
    val after: String,
    val doc: OrgDocument,
    val revisionBefore: String? = null,
    val revisionAfter: String? = null,
)

sealed interface ClockResult {
    /**
     * The files were written; [writes] carries their before/after text for undo.
     * [buffer] is the new text of the unsaved buffer a buffer action was given
     * ([ClockService.clockInBuffer]), which nothing wrote to disk.
     */
    data class Done(val writes: List<FileWrite>, val buffer: String? = null) : ClockResult

    /** Another clock runs (and looks fine); clocking in would switch off it, so ask first. */
    data class NeedsSwitch(val current: RunningClock) : ClockResult

    /** The heading's own clock was already running and nothing else needed closing. */
    data object Continues : ClockResult

    /** Clocking in would close [clocks] that look dangling; ask how to fix each first, keyed by [RunningClock.id]. */
    data class NeedsResolution(val clocks: List<RunningClock>) : ClockResult

    /** The heading or its open clock is gone from the file (edited elsewhere). */
    data object NotFound : ClockResult
}

