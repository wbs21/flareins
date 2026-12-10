package com.rrajath.grove.coremodel.search

import com.rrajath.grove.coreorg.org.OrgTimestamp
import java.time.LocalDate
import java.time.LocalTime

/** Index-row view the matcher operates on (kept android/Room-free). */
data class NoteMeta(
    val fileName: String,
    val lineIndex: Int,
    val title: String,
    val keyword: String?,
    val isDoneKeyword: Boolean,
    val priority: String?,
    val tags: List<String>,
    val inheritedTags: List<String>,
    val scheduled: String?,
    val deadline: String?,
    val closed: String?,
    /** Space-joined bare active timestamps in the note's own body (see NoteEntity). */
    val active: String? = null,
    val createdAt: String?,
    val lastModified: Long,
    /** Heading + body text for plain-term matching (own [tags] match too). */
    val searchText: String,
    /** The heading's own `:ID:` and `:CUSTOM_ID:`, for `id.` searches. */
    val orgId: String? = null,
    val customId: String? = null,
    /** Closed mode-line clock minutes at index time (see `NoteEntity.clockedMinutes`). */
    val clockedMinutes: Int = 0,
) {
    // Parsed once per instance; matching, sorting, and the agenda view would
    // otherwise re-run the timestamp regex per comparison / per agenda day.
    val scheduledTs by tsOf(scheduled)
    val deadlineTs by tsOf(deadline)
    val closedTs by tsOf(closed)
    val createdTs by tsOf(createdAt)

    val scheduledDate: LocalDate? get() = scheduledTs?.date
    val deadlineDate: LocalDate? get() = deadlineTs?.date
    val closedDate: LocalDate? get() = closedTs?.date
    val createdDate: LocalDate? get() = createdTs?.date
    val scheduledTime: LocalTime? get() = scheduledTs?.time
    val deadlineTime: LocalTime? get() = deadlineTs?.time
    val closedTime: LocalTime? get() = closedTs?.time
    val createdTime: LocalTime? get() = createdTs?.time

    /** Every parsed bare active timestamp in the note's body. */
    val activeTimestamps: List<OrgTimestamp> by lazy(LazyThreadSafetyMode.PUBLICATION) {
        active?.let { OrgTimestamp.parseAll(it).filter { ts -> ts.active } } ?: emptyList()
    }

    /**
     * Every calendar day a bare active timestamp puts this note on: a single
     * stamp is one day, a ranged stamp is every day from start to end inclusive.
     */
    val activeDates: List<LocalDate> by lazy(LazyThreadSafetyMode.PUBLICATION) {
        activeTimestamps.flatMap { ts ->
            val end = ts.rangeEnd ?: ts.date
            generateSequence(ts.date) { d -> d.plusDays(1).takeIf { !it.isAfter(end) } }.toList()
        }
    }

    private fun tsOf(raw: String?) = lazy(LazyThreadSafetyMode.PUBLICATION) {
        raw?.let { OrgTimestamp.parse(it) }
    }
}
