package com.rrajath.grove.taskeditor.ui.vault

import android.content.Intent
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import androidx.core.net.toUri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.rrajath.grove.coremodel.AppDispatchers
import com.rrajath.grove.orgeditorui.R as EditorUiR
import com.rrajath.grove.taskeditor.R
import com.rrajath.grove.attachlib.attach.AttachmentBase
import com.rrajath.grove.attachlib.attach.AttachmentInventory
import com.rrajath.grove.attachlib.attach.AttachmentLink
import com.rrajath.grove.attachlib.attach.DirPin
import com.rrajath.grove.attachlib.attach.FileRewrite
import com.rrajath.grove.attachlib.attach.FollowAction
import com.rrajath.grove.attachlib.attach.orgIdsIn
import com.rrajath.grove.coreorg.clock.ClockFix
import com.rrajath.grove.taskeditor.ui.clock.ClockAction
import com.rrajath.grove.taskeditor.ui.clock.ClockActions
import com.rrajath.grove.coreorg.clock.ClockResult
import com.rrajath.grove.coreorg.clock.ClockId
import com.rrajath.grove.coreorg.clock.RunningClock
import com.rrajath.grove.coreorg.org.ArchiveTarget
import com.rrajath.grove.coreorg.org.LocalDates
import com.rrajath.grove.coreorg.org.OrgDocument
import com.rrajath.grove.coreorg.org.OrgHeadline
import com.rrajath.grove.coreorg.org.OrgKeywords
import com.rrajath.grove.coreorg.org.OrgMutations
import com.rrajath.grove.coreorg.org.OrgParser
import com.rrajath.grove.coreorg.org.headingRemap
import com.rrajath.grove.coreorg.org.OrgTimestamp
import com.rrajath.grove.coreorg.org.clocks
import com.rrajath.grove.coreorg.org.runningClock
import com.rrajath.grove.coreorg.org.warmClockCaches
import com.rrajath.grove.coreorg.org.advancedRepeatingPlanning
import com.rrajath.grove.coreorg.org.nextRepeatOccurrence
import com.rrajath.grove.coremodel.sync.SyncTrigger
import com.rrajath.grove.orgeditorui.ui.editor.LinkSearchItem
import com.rrajath.grove.coremodel.ui.util.UiText
import com.rrajath.grove.taskeditor.ui.util.markedDoneMessage
import com.rrajath.grove.taskeditor.port.TaskEditorAppPort
import com.rrajath.grove.taskeditor.port.TaskEditorClock
import com.rrajath.grove.taskeditor.port.TaskEditorIndex
import com.rrajath.grove.taskeditor.port.TaskEditorSettings
import com.rrajath.grove.coreorg.vault.undoFilesNow
import com.rrajath.grove.coreorg.vault.UndoFile
import com.rrajath.grove.taskeditor.vault.AutoArchive
import com.rrajath.grove.taskeditor.vault.StateChangeResult
import com.rrajath.grove.coreorg.vault.Vault
import java.time.LocalDate
import java.time.LocalDateTime
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import com.rrajath.grove.coreui.ui.vault.OutlineSnack
import com.rrajath.grove.coreui.ui.vault.OutlineToast
import com.rrajath.grove.orgeditorui.ui.vault.RefileUiState
import com.rrajath.grove.orgeditorui.ui.vault.headlineAtLine
import com.rrajath.grove.taskeditor.ui.vault.DocumentViewModel.UndoSnapshot

fun DocumentViewModel.setState(headline: OrgHeadline, keyword: String?) {
        val vault = vaultFlow.value ?: return
        if (headline.keyword == keyword) return
        mutate {
            val headline = this.headline(headline) ?: return@mutate
            if (headline.keyword == keyword) return@mutate
            val settings = settings.settings.first()
            when (
                val result = AutoArchive.apply(
                    vault, settings, loaded.document, loaded.fileName, headline, keyword, LocalDateTime.now(),
                )
            ) {
                is StateChangeResult.Plain -> {
                    publish(loaded.fileName, loaded.document, result.doc)
                    val after = result.doc.headlines.firstOrNull { it.lineIndex == headline.lineIndex }
                    after?.let { advancedRepeatingPlanning(headline, it, keyword, loaded.document.keywords) }
                        ?.takeIf { it.any }
                        ?.let { _repeatAdvanced.value = RepeatAdvance(headline.lineIndex, it, ++eventId) }
                    saveDoc(loaded.fileName, result.text, "state set", result.doc)
                    // A recurring task keeps its keyword and just moves its date, so say where it went.
                    val next = after?.let { nextRepeatOccurrence(headline, it) }
                    if (next != null) {
                        undoSnapshot = UndoSnapshot(listOf(loaded.fileName to loaded.document.text))
                        showSnack(markedDoneMessage(next, LocalDate.now()))
                    } else {
                        showToast(UiText.res(R.string.metadata_toast_state, keyword ?: UiText.res(R.string.metadata_toast_none)))
                    }
                }
                is StateChangeResult.Archived -> {
                    undoSnapshot = UndoSnapshot(
                        if (result.sourceFile == result.destFile) {
                            listOf(result.sourceFile to loaded.document.text)
                        } else {
                            listOf(loaded.fileName to loaded.document.text, result.destFile to result.destTextBefore)
                        }
                    )
                    _selectedLines.value = emptySet()
                    publish(loaded.fileName, loaded.document, result.sourceDoc)
                    if (result.destFile != loaded.fileName) withContext(dispatchers.io) { vault.save(result.destFile, result.destText) }
                    saveDoc(loaded.fileName, result.sourceText, "state set", result.sourceDoc)
                    if (result.destFile != loaded.fileName) {
                        followAttachments(
                            listOf(
                                FileRewrite(loaded.fileName, loaded.document.text, result.sourceText),
                                FileRewrite(result.destFile, result.destTextBefore, result.destText),
                            ),
                            FollowAction.Archived,
                        )
                    }
                    showSnack(UiText.res(R.string.snack_marked_done_refiled, result.label))
                }
            }
        }
    }

    /**
     * Read mode: tap a checklist item's box to toggle it done ([lineIndex] is
     * absolute into the document — a [BlockParser.ListItem]'s body-relative line
     * plus the owning headline's `bodyStart`).
     */
fun DocumentViewModel.toggleChecklistDone(lineIndex: Int) =
        mutateChecklistItem(lineIndex, OrgMutations::toggleCheckboxDone)

    /** Read mode: long-press a checklist item's box to toggle it in-progress. */
fun DocumentViewModel.toggleChecklistProgress(lineIndex: Int) =
        mutateChecklistItem(lineIndex, OrgMutations::toggleCheckboxProgress)

internal fun DocumentViewModel.mutateChecklistItem(lineIndex: Int, mutate: (OrgDocument, Int) -> String?) {
        vaultFlow.value ?: return
        this.mutate {
            val lineIndex = bodyLine(lineIndex) ?: return@mutate
            val newText = withContext(dispatchers.default) {
                mutate(loaded.document, lineIndex)
            } ?: return@mutate
            val newDoc = withContext(dispatchers.default) {
                OrgParser.parse(newText, loaded.document.keywords)
            }
            publish(loaded.fileName, loaded.document, newDoc)
            saveDoc(loaded.fileName, newText, "checklist toggled", newDoc)
        }
    }

fun DocumentViewModel.setScheduled(headline: OrgHeadline, ts: OrgTimestamp?) =
        setPlanning(headline, R.string.planning_toast_scheduled, R.string.planning_toast_scheduled_cleared, ts) { d, h ->
            OrgMutations.setScheduled(d, h, ts)
        }

fun DocumentViewModel.setDeadline(headline: OrgHeadline, ts: OrgTimestamp?) =
        setPlanning(headline, R.string.planning_toast_deadline, R.string.planning_toast_deadline_cleared, ts) { d, h ->
            OrgMutations.setDeadline(d, h, ts)
        }

    /** Read mode's metadata sheet: priority/tag chips write straight to disk. */
fun DocumentViewModel.setPriority(headline: OrgHeadline, priority: Char?) {
        vaultFlow.value ?: return
        mutate {
            val headline = this.headline(headline) ?: return@mutate
            val (newText, newDoc) = withContext(dispatchers.default) {
                val text = OrgMutations.setPriority(loaded.document, headline, priority)
                text to OrgParser.parse(text, loaded.document.keywords)
            }
            publish(loaded.fileName, loaded.document, newDoc)
            saveDoc(loaded.fileName, newText, "priority set", newDoc)
            showToast(UiText.res(R.string.metadata_toast_priority, priority?.let { "#$it" } ?: UiText.res(R.string.metadata_toast_none)))
        }
    }

fun DocumentViewModel.setTags(headline: OrgHeadline, tags: List<String>) {
        vaultFlow.value ?: return
        mutate {
            val headline = this.headline(headline) ?: return@mutate
            val (newText, newDoc) = withContext(dispatchers.default) {
                val text = OrgMutations.setTags(loaded.document, headline, tags)
                text to OrgParser.parse(text, loaded.document.keywords)
            }
            publish(loaded.fileName, loaded.document, newDoc)
            saveDoc(loaded.fileName, newText, "tags set", newDoc)
        }
    }

    /**
     * Both planning dates in one edit: what the Dates screen commits. The toast
     * names whichever dates survived so clearing one is still acknowledged.
     */
fun DocumentViewModel.setPlanningDates(
        headline: OrgHeadline,
        scheduled: OrgTimestamp?,
        deadline: OrgTimestamp?,
        active: List<OrgTimestamp>,
    ) {
        vaultFlow.value ?: return
        mutate {
            val headline = this.headline(headline) ?: return@mutate
            val (newText, newDoc) = withContext(dispatchers.default) {
                val text = OrgMutations.setPlanningAndActiveTimestamps(
                    loaded.document, headline, scheduled, deadline, active,
                )
                text to OrgParser.parse(text, loaded.document.keywords)
            }
            publish(loaded.fileName, loaded.document, newDoc)
            saveDoc(loaded.fileName, newText, "planning edit", newDoc)
            val fmt = LocalDates.formatter("EEEMMMd", "EEE, MMM d")
            val parts = listOfNotNull(
                scheduled?.let { app.string(R.string.planning_toast_scheduled, it.date.format(fmt)) },
                deadline?.let { app.string(R.string.planning_toast_deadline, it.date.format(fmt)) },
                active.firstOrNull()?.let {
                    if (active.size > 1) app.string(R.string.planning_toast_event_more, it.date.format(fmt), active.size - 1)
                    else app.string(R.string.planning_toast_event, it.date.format(fmt))
                },
            )
            showToast(
                if (parts.isEmpty()) UiText.res(R.string.planning_toast_cleared)
                else UiText.raw(parts.joinToString("  ·  ")) // the parts are already translated
            )
        }
    }

    /** [setLabel] takes the formatted date; [clearedLabel] is shown when [ts] is null. */
internal fun DocumentViewModel.setPlanning(
        headline: OrgHeadline,
        @StringRes setLabel: Int,
        @StringRes clearedLabel: Int,
        ts: OrgTimestamp?,
        block: (OrgDocument, OrgHeadline) -> String,
    ) {
        vaultFlow.value ?: return
        mutate {
            val headline = this.headline(headline) ?: return@mutate
            val (newText, newDoc) = withContext(dispatchers.default) {
                val text = block(loaded.document, headline)
                text to OrgParser.parse(text, loaded.document.keywords)
            }
            publish(loaded.fileName, loaded.document, newDoc)
            saveDoc(loaded.fileName, newText, "planning edit", newDoc)
            showToast(
                if (ts == null) UiText.res(clearedLabel)
                else UiText.res(setLabel, LocalDates.format(ts.date, "EEEMMMd", "EEE, MMM d"))
            )
        }
    }

    /** Metadata sheet's "Generate org-id": writes a fresh `:ID:` into the heading's PROPERTIES drawer. */
fun DocumentViewModel.generateId(headline: OrgHeadline) {
        vaultFlow.value ?: return
        mutate {
            val headline = this.headline(headline) ?: return@mutate
            val newId = orgIds(1).single()
            val (newText, newDoc) = withContext(dispatchers.default) {
                val text = OrgMutations.upsertProperty(loaded.document, headline, "ID", newId)
                text to OrgParser.parse(text, loaded.document.keywords)
            }
            publish(loaded.fileName, loaded.document, newDoc)
            saveDoc(loaded.fileName, newText, "org-id generated", newDoc)
            showToast(UiText.res(R.string.metadata_toast_org_id_generated))
        }
    }

