// i18n: org syntax written to disk, never translate
package com.rrajath.grove.checkinfeature.checkin

import com.rrajath.grove.coreorg.org.CanonicalContent
import java.time.LocalDate
import java.time.YearMonth

/** One check-in project, backed by one `.org` file under `checkins/`. */
data class CheckinProject(
    val fileName: String,
    val title: String,
    val description: String,
    val order: Int,
    val archived: Boolean,
    val dates: List<LocalDate>,
) {
    val totalCount: Int get() = dates.size

    fun countsByDay(): Map<LocalDate, Int> =
        dates.groupingBy { it }.eachCount()
}

/**
 * Parser/writer for the check-in `.org` format. Dates repeat once per check-in,
 * so a day with three check-ins has three identical lines.
 */
object CheckinOrg {
    private val DATE_LINE = Regex("""^\s*-\s*\[(\d{4}-\d{2}-\d{2})]\s*$""")

    fun parse(fileName: String, text: String): CheckinProject {
        var title = fileName.removeSuffix(".org")
        var description = ""
        var order = 0
        var archived = false
        val dates = mutableListOf<LocalDate>()
        for (raw in text.lineSequence()) {
            val line = raw.trim()
            when {
                line.startsWith("#+TITLE:", ignoreCase = true) ->
                    title = line.substringAfter(':').trim().ifEmpty { title }
                line.startsWith("#+DESCRIPTION:", ignoreCase = true) ->
                    description = line.substringAfter(':').trim()
                line.startsWith("#+ORDER:", ignoreCase = true) ->
                    order = line.substringAfter(':').trim().toIntOrNull() ?: order
                line.startsWith("#+ARCHIVED:", ignoreCase = true) ->
                    archived = line.substringAfter(':').trim().equals("true", ignoreCase = true)
                else -> DATE_LINE.matchEntire(line)?.let {
                    runCatching { LocalDate.parse(it.groupValues[1]) }.getOrNull()?.let(dates::add)
                }
            }
        }
        return CheckinProject(
            fileName = fileName,
            title = title,
            description = description,
            order = order,
            archived = archived,
            dates = dates.sortedDescending(),
        )
    }

    fun render(project: CheckinProject): String = buildString {
        append("#+TITLE: ").append(project.title.trim().replace('\n', ' ')).append('\n')
        val description = project.description.trim().replace('\n', ' ')
        if (description.isNotEmpty()) {
            append("#+DESCRIPTION: ").append(description).append('\n')
        }
        append("#+TYPE: flareins-checkin\n")
        append("#+VERSION: 1\n")
        append("#+ORDER: ").append(project.order).append('\n')
        append("#+ARCHIVED: ").append(if (project.archived) "true" else "false").append('\n')
        val byMonth = project.dates.groupBy { YearMonth.from(it) }
            .toSortedMap(compareByDescending { it })
        for ((month, dates) in byMonth) {
            append('\n').append("* ").append(month).append('\n')
            dates.sortedDescending().forEach { date ->
                append("- [").append(date).append("]\n")
            }
        }
    }

    /**
     * Restore merge for one project file: keep the whole version with more
     * check-ins. A tie keeps the current version, so the merge never replaces a
     * project with an equally sized backup.
     */
    fun mergeByTotal(
        backupText: String,
        currentText: String,
        fileName: String = "current.org",
    ): String {
        val backup = parse("backup.org", backupText)
        val current = parse(fileName, currentText)
        return if (backup.totalCount > current.totalCount) backupText else currentText
    }

    /**
     * Deterministic sync merge: keep the version with more check-ins; on a tie
     * choose the lexicographically smaller canonical-content hash. Swapping the
     * arguments produces the same result.
     */
    fun mergeForSync(aText: String, bText: String): String {
        val a = parse("a.org", aText)
        val b = parse("b.org", bText)
        if (a.totalCount != b.totalCount) {
            return if (a.totalCount > b.totalCount) aText else bText
        }
        return CanonicalContent.sortedFirst(aText, bText)
    }
}
