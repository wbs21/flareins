// i18n: org syntax written to disk, never translate
package com.rrajath.grove.accountfeature.account

import com.rrajath.grove.coreorg.org.CanonicalContent
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.YearMonth
import java.util.UUID

/** One expense entry. Amounts are stored in cents to avoid floating-point drift. */
data class AccountRecord(
    val id: String,
    val date: LocalDate,
    val amountCents: Long,
    val category: String,
    val note: String = "",
)

/**
 * Parser/writer for the single `account.org` file.
 *
 * Each record is an Org heading with a stable short id, the date, and the
 * category as a real Org tag. The amount and optional note live in a property
 * drawer:
 *
 * ```
 * ** [a1b2c3d4] 2026-12-08 :早餐:
 * :PROPERTIES:
 * :AMOUNT: 12.50
 * :NOTE: 豆浆油条
 * :END:
 * ```
 */
object AccountOrg {
    const val FILE_NAME = "account.org"
    const val MAX_CATEGORY_LENGTH = 24
    const val MAX_NOTE_LENGTH = 200

    private val HEADING = Regex("""^\*+\s+\[([a-z0-9]{8})]\s+(\d{4}-\d{2}-\d{2})(?:\s+(.*))?$""")
    private val TAGS = Regex("""(?:^|\s):([^:\s]+(?::[^:\s]+)*):\s*$""")
    private val AMOUNT = Regex("""^\s*:AMOUNT:\s*(.+?)\s*$""")
    private val NOTE = Regex("""^\s*:NOTE:\s*(.*?)\s*$""")
    private val SPACE_OR_COLON = Regex("""[\s\u00a0\u2007\u202f\u3000:：]+""")
    private val DASH_RUN = Regex("""-+""")
    private val LINE_BREAK = Regex("""[\r\n]+""")

    fun parse(text: String): List<AccountRecord> {
        val records = mutableListOf<AccountRecord>()
        var id: String? = null
        var date: LocalDate? = null
        var category: String? = null
        var amount: Long? = null
        var note = ""

        fun flush() {
            val currentId = id ?: return
            val currentDate = date ?: return
            val currentCategory = category ?: return
            val currentAmount = amount ?: return
            records += AccountRecord(currentId, currentDate, currentAmount, currentCategory, note)
            id = null
            date = null
            category = null
            amount = null
            note = ""
        }

        for (raw in text.lineSequence()) {
            val line = raw.trim()
            val heading = HEADING.matchEntire(line)
            if (heading != null) {
                flush()
                id = heading.groupValues[1]
                date = runCatching { LocalDate.parse(heading.groupValues[2]) }.getOrNull()
                val tagGroup = TAGS.find(heading.groupValues[3])?.groupValues?.get(1)
                // i18n: fallback tag for manually edited files; normal records always carry a tag
                category = normalizeCategory(tagGroup?.substringBefore(':').orEmpty())
                    .ifEmpty { "uncategorized" }
                amount = null
                note = ""
                continue
            }
            if (id != null) {
                AMOUNT.matchEntire(line)?.let { match ->
                    amount = parseAmountToCents(match.groupValues[1])
                }
                NOTE.matchEntire(line)?.let { match ->
                    note = normalizeNote(match.groupValues[1])
                }
            }
        }
        flush()
        return records
    }

    fun render(records: List<AccountRecord>): String = buildString {
        // i18n: org metadata, never translate
        append("#+TITLE: Account\n")
        append("#+TYPE: flareins-account\n")
        append("#+VERSION: 1\n")
        val byMonth = records.groupBy { YearMonth.from(it.date) }
            .toSortedMap(compareByDescending { it })
        for ((month, monthRecords) in byMonth) {
            append('\n').append("* ").append(month).append('\n')
            val byDate = monthRecords.groupBy { it.date }
                .toSortedMap(compareByDescending { it })
            for ((date, dayRecords) in byDate) {
                for (record in dayRecords) {
                    append("** [").append(record.id).append("] ")
                        .append(date).append(" :").append(record.category).append(":\n")
                    append(":PROPERTIES:\n")
                    append(":AMOUNT: ").append(formatAmount(record.amountCents)).append('\n')
                    if (record.note.isNotEmpty()) {
                        append(":NOTE: ").append(record.note).append('\n')
                    }
                    append(":END:\n")
                }
            }
        }
    }

    /**
     * Restore merge: current records win by id, backup-only records are added,
     * and duplicate records are removed. Two records count as duplicates when
     * they share an id, or when their date, amount, category and note are all
     * equal (the backup may have re-created an equivalent record under a new
     * id). The first current occurrence wins; backup duplicates are skipped.
     */
    fun merge(backupText: String, currentText: String): List<AccountRecord> {
        val merged = mutableListOf<AccountRecord>()
        val ids = mutableSetOf<String>()
        val content = mutableSetOf<RecordContent>()

        fun add(record: AccountRecord): Boolean {
            if (!ids.add(record.id)) return false
            if (!content.add(record.content())) return false
            merged += record
            return true
        }

        parse(currentText).forEach { add(it) }
        parse(backupText).forEach { add(it) }
        return merged
    }

    /**
     * Deterministic sync merge: ids union, same-id records with different
     * content keep the lexicographically smaller canonical-content hash, and
     * equivalent records under different ids collapse to the smaller id.
     * Swapping the arguments produces the same list.
     */
    fun mergeForSync(aText: String, bText: String): List<AccountRecord> =
        mergeForSync(baseText = null, aText = aText, bText = bText)

    /**
     * Three-way variant used during sync. A record absent from the base is new
     * and kept. A record matching the base on one side but missing on the other
     * was deleted there. A record that changed on both sides falls back to the
     * canonical-content hash.
     */
    /** Stable ids of all records in [text]. */
    fun recordIds(text: String): Set<String> = parse(text).mapTo(mutableSetOf()) { it.id }

    fun mergeForSync(
        baseText: String?,
        aText: String,
        bText: String,
        deletedIds: Set<String> = emptySet(),
    ): List<AccountRecord> {
        val base = baseText?.takeIf { it.isNotBlank() }
            ?.let { parse(it).associateBy(AccountRecord::id) }
            .orEmpty()
        val local = parse(aText).associateBy(AccountRecord::id)
        val remote = parse(bText).associateBy(AccountRecord::id)
        val byId = mutableMapOf<String, AccountRecord>()
        (base.keys + local.keys + remote.keys).forEach { id ->
            val baseRecord = base[id]
            val localRecord = local[id]
            val remoteRecord = remote[id]
            val chosen = when {
                localRecord != null && remoteRecord != null -> when {
                    localRecord.content() == remoteRecord.content() -> localRecord
                    baseRecord != null && localRecord.content() == baseRecord.content() -> remoteRecord
                    baseRecord != null && remoteRecord.content() == baseRecord.content() -> localRecord
                    else -> pickDeterministic(localRecord, remoteRecord)
                }
                localRecord != null ->
                    if (baseRecord != null && localRecord.content() == baseRecord.content()) null
                    else localRecord
                remoteRecord != null ->
                    if (baseRecord != null && remoteRecord.content() == baseRecord.content()) null
                    else remoteRecord
                else -> null
            }
            if (chosen != null) byId[id] = chosen
        }
        val byContent = mutableMapOf<String, AccountRecord>()
        byId.values.sortedBy { it.id }.forEach { record ->
            val key = recordKey(record)
            val existing = byContent[key]
            if (existing == null || record.id < existing.id) byContent[key] = record
        }
        return byContent.values
            .filterNot { it.id in deletedIds }
            .sortedWith(compareByDescending<AccountRecord> { it.date }.thenBy { it.id })
    }

    fun mergeForSyncText(aText: String, bText: String): String = render(mergeForSync(aText, bText))

    fun mergeForSyncText(
        baseText: String?,
        aText: String,
        bText: String,
        deletedIds: Set<String> = emptySet(),
    ): String = render(mergeForSync(baseText, aText, bText, deletedIds))

    private fun pickDeterministic(a: AccountRecord, b: AccountRecord): AccountRecord =
        if (CanonicalContent.sha256(recordKey(a)) <= CanonicalContent.sha256(recordKey(b))) a else b

    private fun recordKey(record: AccountRecord): String =
        "${record.date}|${record.amountCents}|${record.category}|${record.note}"

    private data class RecordContent(
        val date: LocalDate,
        val amountCents: Long,
        val category: String,
        val note: String,
    )

    private fun AccountRecord.content(): RecordContent =
        RecordContent(date, amountCents, category, note)

    /**
     * Removes leading/trailing spaces and colons, converts only the internal
     * ones to `-`, collapses runs, and length-limits the tag.
     */
    fun normalizeCategory(raw: String): String =
        raw.trim { it.isCategoryEdge() }
            .replace(SPACE_OR_COLON, "-")
            .replace(DASH_RUN, "-")
            .take(MAX_CATEGORY_LENGTH)

    /** Trimmed, single-line, length-limited note. */
    fun normalizeNote(raw: String): String =
        raw.replace(LINE_BREAK, " ").trim().take(MAX_NOTE_LENGTH)

    private fun Char.isCategoryEdge(): Boolean =
        isWhitespace() || this == '\u00a0' || this == '\u2007' ||
            this == '\u202f' || this == '\u3000' || this == ':' || this == '：'

    /** Parses a yuan amount with up to two decimals into cents. */
    fun parseAmountToCents(raw: String): Long? {
        val value = raw.trim().toBigDecimalOrNull() ?: return null
        if (value <= BigDecimal.ZERO) return null
        return runCatching {
            value.setScale(2, RoundingMode.HALF_UP)
                .movePointRight(2)
                .longValueExact()
        }.getOrNull()?.takeIf { it > 0L }
    }

    fun formatAmount(cents: Long): String =
        BigDecimal.valueOf(cents, 2).toPlainString()

    fun newId(existing: Set<String> = emptySet()): String {
        while (true) {
            val id = UUID.randomUUID().toString().replace("-", "").take(8)
            if (id !in existing) return id
        }
    }
}
