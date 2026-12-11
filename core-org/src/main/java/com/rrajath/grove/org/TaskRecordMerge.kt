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

    /**
     * Deterministic sync merge: newest business timestamp wins, then the
     * canonical-content hash. Both arguments may be supplied in either order
     * and produce byte-identical output, so two devices converge on one file.
     * Records are emitted in a stable id/title order.
     */
    fun mergeForSync(aText: String, bText: String): Result =
        mergeForSync(baseText = null, aText = aText, bText = bText)

    /** Stable ids of the top-level records in [text]. */
    fun recordIds(text: String): Set<String> =
        if (text.isBlank()) {
            emptySet()
        } else {
            OrgParser.parse(text).headlines
                .filter { it.level == 1 }
                .flatMap(::idsOf)
                .toSet()
        }

    /**
     * Three-way variant used during sync. Records absent from [baseText] are
     * new and always kept. A record that matches the base on one side and is
     * missing on the other was deleted there; a record that no longer matches
     * the base was modified, and modification wins over deletion.
     */
    fun mergeForSync(
        baseText: String?,
        aText: String,
        bText: String,
        deletedIds: Set<String> = emptySet(),
    ): Result {
        val a = OrgParser.parse(aText)
        val b = OrgParser.parse(bText)
        val aRoots = a.headlines.filter { it.level == 1 }
        val bRoots = b.headlines.filter { it.level == 1 }

        val aRecords = syncRecords(a)
        val bRecords = syncRecords(b)
        val baseRecords = if (baseText.isNullOrBlank()) {
            emptyMap()
        } else {
            syncRecords(OrgParser.parse(baseText))
        }
        val keys = (aRecords.keys + bRecords.keys + baseRecords.keys).sorted()
        val merged = mutableListOf<SyncRecord>()
        keys.forEach { key ->
            val left = aRecords[key].orEmpty()
            val right = bRecords[key].orEmpty()
            val base = baseRecords[key].orEmpty()
            val count = maxOf(left.size, right.size, base.size)
            for (index in 0 until count) {
                resolveSyncRecord(
                    base = base.getOrNull(index),
                    left = left.getOrNull(index),
                    right = right.getOrNull(index),
                )?.let { merged += it }
            }
        }
        if (deletedIds.isNotEmpty()) {
            merged.removeAll { record ->
                record.key.startsWith("id:") && record.key.removePrefix("id:") in deletedIds
            }
        }
        merged.sortWith(
            compareBy<SyncRecord> { it.key }
                .thenBy { CanonicalContent.sha256(it.text) },
        )

        val aHeader = preamble(a, aRoots)
        val bHeader = preamble(b, bRoots)
        val header = when {
            aHeader.isBlank() -> CanonicalContent.normalize(bHeader)
            bHeader.isBlank() -> CanonicalContent.normalize(aHeader)
            else -> CanonicalContent.sortedFirst(aHeader + "\n", bHeader + "\n")
        }
        val body = merged.joinToString("\n\n") { it.text }
        val out = listOf(header.trimEnd(), body)
            .filter { it.isNotEmpty() }
            .joinToString("\n\n")
        return Result(
            text = if (out.isEmpty()) out else "$out\n",
            replaced = pairedCount(aRecords, bRecords),
            added = merged.size - pairedCount(aRecords, bRecords),
        )
    }

    private data class SyncRecord(
        val key: String,
        val text: String,
        val latest: LocalDateTime?,
    )

    private fun syncRecords(doc: OrgDocument): Map<String, List<SyncRecord>> {
        val result = linkedMapOf<String, MutableList<SyncRecord>>()
        doc.headlines.filter { it.level == 1 }.forEach { headline ->
            val id = idsOf(headline).firstOrNull()
            val key = if (id != null) "id:$id" else "title:${titleKey(headline)}"
            result.getOrPut(key) { mutableListOf() } += SyncRecord(
                key = key,
                text = CanonicalContent.normalize(subtreeText(doc, headline)).trimEnd(),
                latest = latestTimestamp(doc, headline),
            )
        }
        result.values.forEach { records ->
            records.sortBy { CanonicalContent.sha256(it.text) }
        }
        return result
    }

    private fun resolveSyncRecord(
        base: SyncRecord?,
        left: SyncRecord?,
        right: SyncRecord?,
    ): SyncRecord? = when {
        left != null && right != null -> when {
            left.text == right.text -> left
            base != null && left.text == base.text -> right
            base != null && right.text == base.text -> left
            else -> pickNewer(left, right)
        }
        left != null -> if (base != null && left.text == base.text) null else left
        right != null -> if (base != null && right.text == base.text) null else right
        else -> null
    }

    private fun pickNewer(a: SyncRecord, b: SyncRecord): SyncRecord = when {
        a.text == b.text -> a
        a.latest != null && b.latest == null -> a
        b.latest != null && a.latest == null -> b
        a.latest != null && b.latest != null && a.latest != b.latest ->
            if (a.latest.isAfter(b.latest)) a else b
        CanonicalContent.sha256(a.text) <= CanonicalContent.sha256(b.text) -> a
        else -> b
    }

    private fun pairedCount(
        a: Map<String, List<SyncRecord>>,
        b: Map<String, List<SyncRecord>>,
    ): Int = (a.keys + b.keys).sumOf { key ->
        minOf(a[key].orEmpty().size, b[key].orEmpty().size)
    }

    private fun preamble(doc: OrgDocument, roots: List<OrgHeadline>): String {
        val first = roots.firstOrNull()?.lineIndex ?: return ""
        return doc.lines.subList(0, first).joinToString("\n")
    }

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
