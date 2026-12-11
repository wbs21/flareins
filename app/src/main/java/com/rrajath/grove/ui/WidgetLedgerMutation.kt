package com.rrajath.grove.ui

import android.util.Log
import com.rrajath.grove.attachlib.attach.FileRewrite
import com.rrajath.grove.coreorg.org.OrgMutations
import com.rrajath.grove.coreorg.org.PlanningKind
import com.rrajath.grove.coreorg.vault.Vault
import com.rrajath.grove.coremodel.settings.SettingsSource
import com.rrajath.grove.taskeditor.ui.vault.relocateHeadline
import com.rrajath.grove.taskeditor.vault.AutoArchive
import com.rrajath.grove.taskeditor.vault.StateChangeResult
import com.rrajath.grove.widgetfeature.widget.LedgerDoneWrite
import kotlinx.coroutines.flow.first
import java.time.LocalDate
import java.time.LocalDateTime

private const val TAG = "GroveWidget" // i18n: log tag, same as LedgerWidget

/**
 * The Ledger widget's write path, implemented by `:app` because it depends on
 * the task editor's archive/relocation policy. The widget only receives the
 * [LedgerDoneWrite] result and never links against `:task-editor`.
 */
suspend fun markLedgerRowDone(
    vault: Vault,
    fileName: String,
    lineIndex: Int,
    title: String?,
    planningKind: String?,
    activeDate: String?,
    settings: SettingsSource,
    now: LocalDateTime = LocalDateTime.now(),
): LedgerDoneWrite? = vault.withWriteLock {
    val doc = vault.open(fileName)
        ?: return@withWriteLock run { Log.w(TAG, "vault.open returned null for $fileName"); null }
    val headline = title?.let { doc.relocateHeadline(lineIndex, it) }
        ?: return@withWriteLock run {
            Log.w(TAG, "row $fileName:$lineIndex is out of date; redrawing instead of writing") // i18n: log
            LedgerDoneWrite(listOf(fileName to doc.text), "ledger widget row out of date", wrote = false) // i18n: log
        }
    val keyword = headline.keyword
    if (keyword == null) {
        val newText = when {
            activeDate != null ->
                runCatching { LocalDate.parse(activeDate) }.getOrNull()
                    ?.let { OrgMutations.advanceActiveTimestamp(doc, headline, it, now) }
            planningKind != null ->
                runCatching { PlanningKind.valueOf(planningKind) }.getOrNull()
                    ?.let { OrgMutations.advanceRepeatingPlanning(doc, headline, it, now) }
            else -> null
        } ?: return@withWriteLock run {
            Log.w(TAG, "headline at $fileName:$lineIndex has no keyword and nothing to advance")
            null
        }
        vault.save(fileName, newText)
        return@withWriteLock LedgerDoneWrite(listOf(fileName to newText), "ledger widget advance repeater") // i18n: log
    }
    if (doc.keywords.isDone(keyword)) {
        return@withWriteLock run { Log.i(TAG, "headline at $fileName:$lineIndex is already done ($keyword)"); null }
    }
    val doneKeyword = doc.keywords.done.firstOrNull()
        ?: return@withWriteLock run { Log.w(TAG, "no done keyword configured; keywords=${doc.keywords}"); null }
    val reason = "ledger widget mark done" // i18n: log
    when (val result = AutoArchive.apply(vault, settings.settings.first(), doc, fileName, headline, doneKeyword, now)) {
        is StateChangeResult.Plain -> {
            vault.save(fileName, result.text)
            LedgerDoneWrite(listOf(fileName to result.text), reason)
        }
        is StateChangeResult.Archived -> {
            vault.save(fileName, result.sourceText)
            if (result.destFile == fileName) {
                LedgerDoneWrite(listOf(fileName to result.sourceText), reason)
            } else {
                vault.save(result.destFile, result.destText)
                LedgerDoneWrite(
                    reindex = listOf(fileName to result.sourceText, result.destFile to result.destText),
                    reason = reason,
                    archived = listOf(
                        FileRewrite(fileName, doc.text, result.sourceText),
                        FileRewrite(result.destFile, result.destTextBefore, result.destText),
                    ),
                )
            }
        }
    }
}
