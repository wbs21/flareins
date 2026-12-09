// i18n: org syntax written to disk, never translate
package com.rrajath.grove.accountfeature.account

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
    val purpose: String,
)

/**
 * Parser/writer for the single `account.org` file.
 *
 * Each record is an Org heading with a stable short id, the date, and the
 * purpose as a real Org tag. The amount lives in a property drawer:
 *
 * ```
 * ** [a1b2c3d4] 2026-12-08 :早餐:
 * :PROPERTIES:
 * :AMOUNT: 12.50
 * :END:
 * ```
 */
object AccountOrg {
    const val FILE_NAME = "account.org"
    const val MAX_PURPOSE_LENGTH = 24

    private val HEADING = Regex("""^\*+\s+\[([a-z0-9]{8})]\s+(\d{4}-\d{2}-\d{2})(?:\s+(.*))?$""")
    private val TAGS = Regex("""(?:^|\s):([^:\s]+(?::[^:\s]+)*):\s*$""")
    private val AMOUNT = Regex("""^\s*:AMOUNT:\s*(.+?)\s*$""")
    private val SPACE_OR_COLON = Regex("""[\s\u00a0\u2007\u202f\u3000:：]+""")
    private val DASH_RUN = Regex("""-+""")

    fun parse(text: String): List<AccountRecord> {
        val records = mutableListOf<AccountRecord>()
        var id: String? = null
        var date: LocalDate? = null
        var purpose: String? = null
        var amount: Long? = null

        fun flush() {
            val currentId = id ?: return
            val currentDate = date ?: return
            val currentPurpose = purpose ?: return
            val currentAmount = amount ?: return
            records += AccountRecord(currentId, currentDate, currentAmount, currentPurpose)
            id = null
            date = null
            purpose = null
            amount = null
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
                purpose = normalizePurpose(tagGroup?.substringBefore(':').orEmpty())
                    .ifEmpty { "uncategorized" }
                amount = null
                continue
            }
            if (id != null) {
                AMOUNT.matchEntire(line)?.let { match ->
                    amount = parseAmountToCents(match.groupValues[1])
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
                        .append(date).append(" :").append(record.purpose).append(":\n")
                    append(":PROPERTIES:\n")
                    append(":AMOUNT: ").append(formatAmount(record.amountCents)).append('\n')
                    append(":END:\n")
                }
            }
        }
    }

    /** Restore merge: current records win by id; backup-only records are added. */
    fun merge(backupText: String, currentText: String): List<AccountRecord> {
        val current = parse(currentText)
        val ids = current.mapTo(mutableSetOf()) { it.id }
        val merged = current.toMutableList()
        for (record in parse(backupText)) {
            if (ids.add(record.id)) merged += record
        }
        return merged
    }

    /**
     * Removes leading/trailing spaces and colons, converts only the internal
     * ones to `-`, collapses runs, and length-limits the tag.
     */
    fun normalizePurpose(raw: String): String =
        raw.trim { it.isPurposeEdge() }
            .replace(SPACE_OR_COLON, "-")
            .replace(DASH_RUN, "-")
            .take(MAX_PURPOSE_LENGTH)

    private fun Char.isPurposeEdge(): Boolean =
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
