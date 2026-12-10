package com.rrajath.grove.coreorg.org

import java.time.LocalDateTime
import java.time.LocalTime

/**
 * Record-level merge for a task file during backup restore.
 *
 * A task file's top-level headings are the records. Records match by their
 * stable `:ID:`/`:CUSTOM_ID:` value when both sides carry one, otherwise by
 * level + title (in order, for duplicate titles). A matched record keeps the
 * version whose latest timestamp is later. Records missing from one side are
 * preserved, so a restore only adds/updates records and never drops tasks.
 *
 * "Latest timestamp" is the maximum of the record's structured dates:
 * SCHEDULED/DEADLINE/CLOSED, `:CREATED:`/`:LAST_REPEAT:`-style properties,
 * active timestamps, and LOGBOOK entries (including clocks). A record with
 * dates beats one without; when neither side has a date, or the dates tie,
 * the current version wins.
 */
object TaskRecordMerge {

    data class Result(
        val text: String,
        /** Records whose current subtree was replaced by a newer backup version. */
        val replaced: Int,
        /** Backup-only records appended to the current file. */
        val added: Int,
    )

    fun merge(currentText: String, backupText: String): Result {
        if (currentText.isBlank()) return Result(backupText, replaced = 0, added = 0)

        val current = OrgParser.parse(currentText)
        val backup = OrgParser.parse(backupText)
        val currentRoots = current.headlines.filter { it.level == 1 }
        val backupRoots = backup.headlines.filter { it.level == 1 }
        if (backupRoots.isEmpty()) return Result(currentText, replaced = 0, added = 0)

        val usedBackup = BooleanArray(backupRoots.size)
        val byId = mutableMapOf<String, ArrayDeque<Int>>()
        val byTitle = mutableMapOf<String, ArrayDeque<Int>>()
        backupRoots.forEachIndexed { index, headline ->
            val ids = idsOf(headline)
            if (ids.isEmpty()) {
                byTitle.getOrPut(titleKey(headline)) { ArrayDeque() }.addLast(index)
            } else {
                ids.forEach { id -> byId.getOrPut(id) { ArrayDeque() }.addLast(index) }
            }
        }

        val replacements = mutableMapOf<Int, String>()
        var replaced = 0
        currentRoots.forEachIndexed { currentIndex, currentHeadline ->
            val backupIndex = matchingBackup(currentHeadline, usedBackup, byId, byTitle) ?: return@forEachIndexed
            usedBackup[backupIndex] = true
            val backupHeadline = backupRoots[backupIndex]
            val currentTextRecord = subtreeText(current, currentHeadline)
            val backupTextRecord = subtreeText(backup, backupHeadline)
            if (currentTextRecord != backupTextRecord && backupIsNewer(current, currentHeadline, backup, backupHeadline)) {
                replacements[currentIndex] = backupTextRecord
                replaced++
            }
        }

        val append = backupRoots.filterIndexed { index, _ -> !usedBackup[index] }
            .map { subtreeText(backup, it) }

        val out = mutableListOf<String>()
        out += current.lines.subList(0, currentRoots.firstOrNull()?.lineIndex ?: current.lines.size)
        currentRoots.forEachIndexed { index, headline ->
            out += (replacements[index] ?: subtreeText(current, headline)).split("\n")
        }
        append.forEach { record ->
            if (out.isNotEmpty() && out.last().isNotBlank()) out += ""
            out += record.split("\n")
        }
        return Result(out.joinToString("\n"), replaced = replaced, added = append.size)
    }

    private fun matchingBackup(
        current: OrgHeadline,
        used: BooleanArray,
        byId: Map<String, ArrayDeque<Int>>,
        byTitle: Map<String, ArrayDeque<Int>>,
    ): Int? {
        val ids = idsOf(current)
        if (ids.isNotEmpty()) {
            for (id in ids) {
                val queue = byId[id] ?: continue
                while (queue.isNotEmpty() && used[queue.first()]) queue.removeFirst()
                if (queue.isNotEmpty()) return queue.removeFirst()
            }
            return null
        }
        val queue = byTitle[titleKey(current)] ?: return null
        while (queue.isNotEmpty() && used[queue.first()]) queue.removeFirst()
        return if (queue.isEmpty()) null else queue.removeFirst()
    }

    private fun idsOf(headline: OrgHeadline): List<String> =
        listOfNotNull(headline.id, headline.customId).distinct()

    private fun titleKey(headline: OrgHeadline): String = "${headline.level}\u0000${headline.title}"

    private fun subtreeText(doc: OrgDocument, headline: OrgHeadline): String =
        doc.lines.subList(headline.lineIndex, doc.subtreeEndLine(headline)).joinToString("\n")

    private fun backupIsNewer(
        current: OrgDocument,
        currentHeadline: OrgHeadline,
        backup: OrgDocument,
        backupHeadline: OrgHeadline,
    ): Boolean {
        val backupLatest = latestTimestamp(backup, backupHeadline) ?: return false
        val currentLatest = latestTimestamp(current, currentHeadline)
        return currentLatest == null || backupLatest.isAfter(currentLatest)
    }

    /** Latest structured timestamp in [headline]'s whole subtree, or null when it has none. */
    private fun latestTimestamp(doc: OrgDocument, headline: OrgHeadline): LocalDateTime? {
        var latest: LocalDateTime? = null
        for (record in listOf(headline) + doc.subtree(headline)) {
            for (stamp in timestampsOf(record)) {
                val at = (stamp.rangeEnd ?: stamp.date).atTime(
                    (if (stamp.rangeEnd != null) stamp.endTime else stamp.time) ?: LocalTime.MIN,
                )
                if (latest == null || at.isAfter(latest)) latest = at
            }
        }
        return latest
    }

    private fun timestampsOf(headline: OrgHeadline): List<OrgTimestamp> = buildList {
        headline.planning.scheduled?.let(::add)
        headline.planning.deadline?.let(::add)
        headline.planning.closed?.let(::add)
        addAll(headline.activeTimestamps)
        addAll(headline.dedicatedActiveTimestamps)
        headline.properties.values.forEach { addAll(OrgTimestamp.parseAll(it)) }
        headline.logbook.forEach { addAll(OrgTimestamp.parseAll(it)) }
    }
}
