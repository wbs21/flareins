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

    // --- bulk metadata (outline "Move & indent" selection) ---

    /**
     * The metadata sheet's state chips for several headings: each gets
     * [keyword] with the same done/repeat/auto-archive semantics as [setState]
     * (see [AutoArchive.applyToEach]). One undo step covers the whole batch,
     * archive destinations included.
     */
fun DocumentViewModel.setStateEach(lines: Set<Int>, keyword: String?) {
        val vault = vaultFlow.value ?: return
        mutate {
            val lines = this.lines(lines)
            val settings = settings.settings.first()
            // Re-parses the file once per selected heading and again per archived
            // subtree: keep it off the main thread like applyStructure/editEach.
            val result = withContext(dispatchers.default) {
                AutoArchive.applyToEach(
                    vault, settings, loaded.document, loaded.fileName, lines, keyword, LocalDateTime.now(),
                )
            } ?: return@mutate
            undoSnapshot = UndoSnapshot(
                listOf(loaded.fileName to loaded.document.text) +
                    result.destWrites.map { (file, before, _) -> file to before }
            )
            _selectedLines.value = _selectedLines.value.mapNotNull(result.remap).toSet()
            // Once anything was archived the remap is all-null; don't let it fold
            // the outline's collapsed set away.
            publish(
                loaded.fileName, loaded.document, result.sourceDoc,
                remap = result.remap, uiRemap = result.remap.takeIf { result.archivedTo.isEmpty() },
            )
            result.destWrites.forEach { (file, _, after) ->
                withContext(dispatchers.io) { vault.save(file, after) }
                sync.requestReindex(file, after, "state set")
            }
            saveDoc(loaded.fileName, result.sourceText, "state set", result.sourceDoc)
            followAttachments(
                listOf(FileRewrite(loaded.fileName, loaded.document.text, result.sourceText)) +
                    result.destWrites.map { (file, before, after) -> FileRewrite(file, before, after) },
                FollowAction.Archived,
            )
            val stateMessage = UiText.plural(
                R.plurals.outline_bulk_state, result.changed,
                keyword ?: UiText.res(R.string.metadata_toast_none), result.changed,
            )
            val destinations = result.archivedTo.distinct()
            val refiled = result.archivedTo.size
            showSnack(
                when {
                    destinations.isEmpty() -> stateMessage
                    destinations.size == 1 ->
                        UiText.plural(R.plurals.outline_bulk_state_refiled_to, refiled, stateMessage, refiled, destinations.single())
                    else -> UiText.plural(R.plurals.outline_bulk_state_refiled, refiled, stateMessage, refiled)
                }
            )
        }
    }

fun DocumentViewModel.setPriorityEach(lines: Set<Int>, priority: Char?) =
        // i18n: sync-log reason
        editEach(lines, "priority set", {
            UiText.plural(R.plurals.outline_bulk_priority, it, priority?.let { p -> "#$p" } ?: UiText.res(R.string.metadata_toast_none), it)
        }) { d, h ->
            if (h.priority == priority) null else OrgMutations.setPriority(d, h, priority)
        }

    /** Adds [add] to and removes [remove] from each heading's own tags, leaving its other tags alone. */
fun DocumentViewModel.editTagsEach(lines: Set<Int>, add: Collection<String>, remove: Collection<String>) =
        // i18n: sync-log reason
        editEach(lines, "tags set", { UiText.plural(R.plurals.outline_bulk_tags, it) }) { d, h ->
            val tags = (h.tags - remove.toSet() + add).distinct()
            if (tags == h.tags) null else OrgMutations.setTags(d, h, tags)
        }

fun DocumentViewModel.setPlanningEach(lines: Set<Int>, edit: BulkPlanningEdit) {
        if (edit.isEmpty) return
        // i18n: sync-log reason
        editEach(lines, "planning edit", { UiText.plural(R.plurals.outline_bulk_dates, it) }) { d, h ->
            val (scheduled, deadline, active) = edit.applyTo(h)
            OrgMutations.setPlanningAndActiveTimestamps(d, h, scheduled, deadline, active)
        }
    }

fun DocumentViewModel.addNoteEach(lines: Set<Int>, note: String) {
        if (note.isBlank()) return
        val now = LocalDateTime.now()
        val stamp = OrgTimestamp(now.toLocalDate(), time = now.toLocalTime().withSecond(0).withNano(0), active = false)
        // i18n: sync-log reason
        editEach(lines, "note added", { UiText.plural(R.plurals.outline_bulk_note_added, it) }) { d, h ->
            OrgMutations.appendLogbookNote(d, h, note.trim(), stamp)
        }
    }

    /** A fresh `:ID:` for each heading that has none yet. */
fun DocumentViewModel.generateIdEach(lines: Set<Int>) {
        viewModelScope.launch {
            // editEach's reparsing fallback re-runs the edit for every heading, so
            // allocate for both passes; IDs a discarded pass used are never written.
            val ids = ArrayDeque(orgIds(lines.size * 2))
            // i18n: sync-log reason
            editEach(lines, "org-id generated", { UiText.plural(R.plurals.outline_bulk_org_id, it) }) { d, h ->
                if (h.id != null) null else OrgMutations.upsertProperty(d, h, "ID", ids.removeFirst())
            }
        }
    }

    /** Read mode's "Generate org-id" on a note's intro: promotes it to a heading carrying a fresh `:ID:`. */
fun DocumentViewModel.generateIntroId(describe: String) {
        viewModelScope.launch {
            val id = orgIds(1).single()
            withIntroHeading(describe) { d, h -> OrgMutations.upsertProperty(d, h, "ID", id) }
        }
    }

    /**
     * Apply a section-local [edit] to each heading at [lines] (see
     * [OrgMutations.editEach]) as one undoable step; [message] gets the number
     * of headings that changed.
     */
internal fun DocumentViewModel.editEach(
        lines: Set<Int>,
        syncReason: String,
        message: (Int) -> UiText,
        edit: (OrgDocument, OrgHeadline) -> String?,
    ) {
        vaultFlow.value ?: return
        mutate {
            val lines = this.lines(lines)
            val result = withContext(dispatchers.default) {
                OrgMutations.editEach(loaded.document, lines, edit)
            } ?: return@mutate
            undoSnapshot = UndoSnapshot(listOf(loaded.fileName to loaded.document.text))
            _selectedLines.value = _selectedLines.value.mapNotNull(result.remap).toSet()
            publish(loaded.fileName, loaded.document, result.doc, result.remap)
            saveDoc(loaded.fileName, result.text, syncReason, result.doc)
            showSnack(message(result.applied))
        }
    }

