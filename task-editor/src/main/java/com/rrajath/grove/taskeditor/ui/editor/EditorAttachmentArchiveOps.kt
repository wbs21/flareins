package com.rrajath.grove.taskeditor.ui.editor

import com.rrajath.grove.coreorg.clock.ClockFix
import com.rrajath.grove.coreorg.clock.ClockId
import com.rrajath.grove.coreorg.clock.ClockResult
import com.rrajath.grove.coreorg.clock.FileWrite
import com.rrajath.grove.taskeditor.ui.clock.ClockAction
import com.rrajath.grove.taskeditor.ui.clock.ClockActions
import kotlinx.coroutines.flow.SharedFlow
import android.annotation.SuppressLint
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.rrajath.grove.coremodel.AppDispatchers
import com.rrajath.grove.taskeditor.R
import com.rrajath.grove.attachlib.attach.AttachDirChange
import com.rrajath.grove.attachlib.attach.AttachDirMoves
import com.rrajath.grove.attachlib.attach.AttachFileContext
import com.rrajath.grove.attachlib.attach.AttachMoveOutcome
import com.rrajath.grove.attachlib.attach.AttachOwner
import com.rrajath.grove.attachlib.attach.AttachmentFollow
import com.rrajath.grove.attachlib.attach.AttachmentInventory
import com.rrajath.grove.attachlib.attach.AttachmentLifecycle
import com.rrajath.grove.attachlib.attach.orgIdsIn
import com.rrajath.grove.attachlib.attach.FileRewrite
import com.rrajath.grove.attachlib.attach.FollowAction
import com.rrajath.grove.attachlib.attach.applyMoveOutcomeText
import com.rrajath.grove.attachlib.attach.attachOwners
import com.rrajath.grove.attachlib.attach.fileOwner
import com.rrajath.grove.attachlib.attach.rewritesFor
import com.rrajath.grove.attachlib.attach.withAttachedOwner
import com.rrajath.grove.coreorg.org.OrgDocument
import com.rrajath.grove.coreorg.org.OrgHeadline
import com.rrajath.grove.coreorg.org.OrgKeywords
import com.rrajath.grove.coreorg.org.OrgMutations
import com.rrajath.grove.coreorg.org.OrgParser
import com.rrajath.grove.coreorg.org.OrgTimestamp
import com.rrajath.grove.coreorg.org.findLines
import com.rrajath.grove.coreorg.org.newOrgId
import com.rrajath.grove.coreorg.org.nextRepeatOccurrence
import com.rrajath.grove.coremodel.settings.SettingsSource
import com.rrajath.grove.coremodel.sync.SyncTrigger
import com.rrajath.grove.coremodel.ui.util.UiText
import com.rrajath.grove.taskeditor.ui.util.markedDoneMessage
import com.rrajath.grove.taskeditor.port.TaskEditorClock
import com.rrajath.grove.taskeditor.port.TaskEditorIndex
import com.rrajath.grove.taskeditor.ui.vault.NoteRef
import com.rrajath.grove.coreui.ui.vault.OutlineSnack
import com.rrajath.grove.taskeditor.ui.vault.headlineFor
import com.rrajath.grove.coreorg.vault.restoreUnchanged
import com.rrajath.grove.coreorg.vault.UndoFile
import com.rrajath.grove.taskeditor.vault.AutoArchive
import com.rrajath.grove.taskeditor.vault.StateChangeResult
import com.rrajath.grove.coreorg.vault.Vault
import java.time.LocalDate
import java.time.LocalDateTime
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import com.rrajath.grove.orgeditorui.ui.editor.LinkPickerSearchOutcome
import com.rrajath.grove.orgeditorui.ui.editor.LinkPickerUiState
import com.rrajath.grove.orgeditorui.ui.editor.LinkSearchItem

internal data class ArchiveUndo(
        val files: List<UndoFile>,
        val fileName: String,
        val lineIndex: Int,
        val buffer: String,
        val ownedSpan: IntRange?,
        val ownedLines: List<String>?,
    )


fun EditorViewModel.undo() {
        val snap = archiveUndo ?: return
        archiveUndo = null
        _snack.value = null
        viewModelScope.launch {
            val vault = vaultFlow.value ?: return@launch
            // Refused when a file changed since the archive: restoring would drop that change.
            val (rewrites, revision) = withContext(dispatchers.io) {
                vault.withWriteLock {
                    val rewrites = vault.rewritesFor(snap.files.map { it.fileName to it.before })
                    if (!vault.restoreUnchanged(snap.files)) null else rewrites to vault.revision(snap.fileName)
                }
            } ?: return@launch showSnack(UiText.res(R.string.undo_file_changed), undoable = false)
            snap.files.forEach { sync.requestReindex(it.fileName, it.before, "note undo") }
            attachFollow.filesRewritten(rewrites, FollowAction.Undone)
            _state.update {
                it.copy(
                    fileName = snap.fileName,
                    lineIndex = snap.lineIndex,
                    buffer = snap.buffer,
                    ownedSpan = snap.ownedSpan,
                    ownedLines = snap.ownedLines,
                    dirty = false,
                    loadedRevision = revision,
                    bufferRevision = it.bufferRevision + 1,
                )
            }
        }
    }


internal suspend fun EditorViewModel.setAttachBaseline(fileName: String, doc: OrgDocument) {
        attachBaseline = withContext(dispatchers.default) { doc.attachOwners() }
        attachBaselineFile = fileName
    }

    /** An attach gave [owner] its `:ID:` (or used it): a later `:DIR:` edit must move its files. */

fun EditorViewModel.noteAttachedOwner(owner: AttachOwner) {
        if (attachBaselineFile == null) attachBaselineFile = _state.value.fileName
        attachBaseline = withAttachedOwner(attachBaseline, owner)
    }

    /**
     * After an explicit save: finds attach dirs a `:DIR:` edit moved away from
     * their files. None runs [then] now; otherwise the notice waits for OK
     * ([acknowledgeAttachDirNotice]), which moves the files and runs [then].
     */

internal fun EditorViewModel.checkAttachDirs(then: () -> Unit) {
        viewModelScope.launch {
            val changes = runCatching { detectAttachDirChanges() }.getOrDefault(emptyList())
            if (changes.isEmpty()) then() else _attachDirNotice.value = AttachDirNotice(changes, then)
        }
    }


internal suspend fun EditorViewModel.detectAttachDirChanges(): List<AttachDirChange> {
        val s = _state.value
        if (s.error != null || s.fileName.isEmpty()) return emptyList()
        val vault = vaultFlow.value ?: return emptyList()
        val doc = withContext(dispatchers.io) { vault.open(s.fileName) } ?: return emptyList()
        if (attachBaselineFile != s.fileName) {
            // The note moved to another file (refile): start over from there.
            setAttachBaseline(s.fileName, doc)
            return emptyList()
        }
        val changes = attachDirMoves.detect(s.fileName, attachBaseline, doc)
        setAttachBaseline(s.fileName, doc)
        return changes
    }

    /** OK on the attach-dir notice: move the files, then continue (e.g. leave the editor). */

fun EditorViewModel.acknowledgeAttachDirNotice() {
        val notice = _attachDirNotice.value ?: return
        if (notice.busy) return
        _attachDirNotice.value = notice.copy(busy = true)
        viewModelScope.launch {
            val outcome = attachDirMoves.apply(notice.changes)
            if (outcome.editsText) applyMoveText(outcome)
            _attachDirNotice.value = null
            notice.then()
        }
    }

    /**
     * After a dir move: point links at files renamed on a clash, and give a
     * heading left with no folder its new `:ID:` (see [AttachMoveOutcome]), on
     * disk and in this buffer. Renames keep the lines; an `:ID:` inserts lines,
     * so the buffer's span (and any line after an insertion) shifts with it.
     * When the buffer can't be patched, the editor is left on the old revision,
     * so the next save asks to reload instead of overwriting the new `:ID:`.
     */

internal suspend fun EditorViewModel.applyMoveText(outcome: AttachMoveOutcome) = saveMutex.withLock {
        val s = _state.value
        val vault = vaultFlow.value ?: return@withLock
        var before: String? = null
        var after: String? = null
        val (doc, edit) = vault.withWriteLock {
            before = withContext(dispatchers.io) { vault.revision(s.fileName) }
            val doc = withContext(dispatchers.io) { vault.open(s.fileName) } ?: return@withLock
            val edit = applyMoveOutcomeText(doc, outcome)
            if (edit.text == doc.text) return@withLock
            withContext(dispatchers.io) { vault.save(s.fileName, edit.text) }
            after = withContext(dispatchers.io) { vault.revision(s.fileName) }
            doc to edit
        }
        sync.requestReindex(s.fileName, edit.text, "attachment moved")
        setAttachBaseline(s.fileName, OrgParser.parse(edit.text, doc.keywords))
        val hint = s.ownedSpan?.first ?: s.regionRange?.first
        val patch = patchBufferForEdit(s.buffer, doc.lines, edit.text.split("\n"), edit.insertions, hint)
        _state.update { cur ->
            if (cur.fileName != s.fileName || cur.loadedRevision != before) return@update cur
            val untouched = cur.buffer == s.buffer
            if (patch == null || (!untouched && patch.buffer != s.buffer)) {
                // Lines moved or the buffer changed meanwhile: only the old in-place
                // rename case can keep the buffer as is.
                return@update if (edit.insertions.isEmpty()) cur.copy(loadedRevision = after) else cur
            }
            val buffer = if (untouched) patch.buffer else cur.buffer
            val shift = { line: Int -> line + edit.insertions.filter { (at, _) -> at < line }.sumOf { it.second } }
            cur.copy(
                loadedRevision = after,
                buffer = buffer,
                bufferRevision = if (buffer != cur.buffer) cur.bufferRevision + 1 else cur.bufferRevision,
                ownedSpan = cur.ownedSpan?.let { patch.start until patch.start + patch.count },
                ownedLines = cur.ownedSpan?.let { linesIn(edit.text.split("\n"), patch.start until patch.start + patch.count) },
                regionRange = cur.regionRange?.let { patch.start until patch.start + patch.count },
                lineIndex = if (cur.lineIndex >= 0) shift(cur.lineIndex) else cur.lineIndex,
            )
        }
        // The edit is now part of the saved state Discard returns to.
        if (lastExplicitBuffer == s.buffer && patch != null) lastExplicitBuffer = patch.buffer
    }

    /** @return true when the buffer is on disk (including "already was"). */

suspend fun EditorViewModel.headingDeleteAttachments(): AttachmentInventory {
        val lifecycle = attachmentLifecycle() ?: return AttachmentInventory.Empty
        val s = _state.value
        val vault = vaultFlow.value ?: return AttachmentInventory.Empty
        return withContext(dispatchers.io) {
            val doc = vault.open(s.fileName) ?: return@withContext AttachmentInventory.Empty
            val span = ownedSpanNow(doc, s, vault.revision(s.fileName))
                ?: return@withContext AttachmentInventory.Empty
            runCatching { lifecycle.inventoryForSubtrees(s.fileName, doc, setOf(span.first)) }
                .getOrDefault(AttachmentInventory.Empty)
        }
    }

    /**
     * Remove the edited subtree from the file without saving the buffer.
     * Used when discarding a freshly created blank note or deleting a heading
     * from the editor's metadata sheet.
     */

fun EditorViewModel.deleteSubtree(
        attachments: AttachmentInventory? = null,
        onRefused: () -> Unit = {},
        onDeleted: () -> Unit = {},
    ) {
        val s = _state.value
        viewModelScope.launch {
            val vault = vaultFlow.value ?: run { onDeleted(); return@launch }
            var refused = false
            val newText = withContext(dispatchers.io) {
                vault.withWriteLock {
                    val doc = vault.open(s.fileName) ?: return@withWriteLock null
                    val span = ownedSpanNow(doc, s, vault.revision(s.fileName))
                        ?: run { refused = true; return@withWriteLock null }
                    doc.lines.filterIndexed { i, _ -> i !in span }.joinToString("\n").also { vault.save(s.fileName, it) }
                }
            }
            if (refused) {
                showSnack(UiText.res(R.string.editor_delete_note_changed), undoable = false)
                onRefused()
                return@launch
            }
            if (newText != null) {
                sync.requestReindex(s.fileName, newText, "note deleted")
                val lifecycle = attachmentLifecycle()
                if (lifecycle != null && attachments != null && !attachments.isEmpty) {
                    withContext(dispatchers.io) {
                        val remainingIds = orgIdsIn(newText)
                        runCatching {
                            lifecycle.deleteDirs(s.fileName, attachments) { id ->
                                id in remainingIds || lifecycle.heldInDir(s.fileName, id)
                            }
                        }
                    }
                }
            }
            onDeleted()
        }
    }

    // --- link picker (toolbar link flyout: "File or heading") ---
    // The drill-down / live-search state machine and the property-key
    // suggestion counts live in LinkPickerController; forward to it so the
    // view model's public surface stays the same.

