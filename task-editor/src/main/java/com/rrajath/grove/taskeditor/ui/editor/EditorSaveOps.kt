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

fun EditorViewModel.save(force: Boolean = false, explicit: Boolean = true, onSaved: () -> Unit = {}) {
        val initial = _state.value
        if (initial.error != null || (!explicit && !initial.dirty)) {
            onSaved()
            return
        }
        // The idle auto-save must not write a titleless heading; leaving the
        // editor either discards a new blank note or leaves the old title on disk.
        if (!explicit && initial.region == null && isCurrentHeadingBlank() &&
            !currentHeadingHasBody()) {
            onSaved()
            return
        }
        if (!initial.dirty) {
            // An idle auto-save may already have written a `:DIR:` edit.
            checkAttachDirs(onSaved)
            return
        }
        viewModelScope.launch {
            // Serialized: two overlapping saves would both compute a new file
            // text from the same on-disk revision, and the slower one would
            // silently undo the faster one.
            val saved = saveMutex.withLock { writeBuffer(force, explicit) }
            if (saved) if (explicit) checkAttachDirs(onSaved) else onSaved()
        }
    }

    /**
     * The screen went to the background (ON_STOP): write a dirty buffer now, as
     * an auto-save, so a process kill before the idle timer fires can't lose it.
     * Runs even with Auto-save notes off: a background process can be killed at
     * any time, and Discard still reverts what this wrote (see [discardChanges]).
     */

fun EditorViewModel.discardChanges(then: () -> Unit) {
        viewModelScope.launch {
            saveMutex.withLock {
                val base = lastExplicitBuffer
                if (autoSavedSinceExplicit && base != null && _state.value.error == null) {
                    _state.update { it.copy(buffer = base, dirty = true) }
                    writeBuffer(force = false, explicit = true)
                }
                // Never let the idle auto-save write the discarded text afterwards.
                _state.update { it.copy(dirty = false, staleFile = false) }
            }
            then()
        }
    }

    /** Off Main: [attachOwners] is linear but still walks every heading of the file. */

internal suspend fun EditorViewModel.writeBuffer(force: Boolean, explicit: Boolean): Boolean {
        val s = _state.value
        if (s.error != null) return false
        // Another save (e.g. the idle auto-save that fired while the leave
        // dialog was up) got there first; the caller's "then leave" follow-up
        // is still owed.
        if (!s.dirty) return true
        val vault = vaultFlow.value ?: return false
        // The exact text this save is responsible for. Anything typed after
        // this line belongs to the next save, not this one.
        val savedBuffer = s.buffer
        // Subtree editor: the file lines this save wrote, which become the next ownedSpan.
        var writtenSpan: IntRange? = null
        val saved: Pair<String, String?>? = withContext(dispatchers.io) {
            vault.withWriteLock {
                val currentRevision = vault.revision(s.fileName)
                if (!force && currentRevision != s.loadedRevision) {
                    _state.update { it.copy(staleFile = true) }
                    return@withWriteLock null
                }
                // Parsing and the subtree splice are pure CPU on a whole file; keep them
                // off the main thread so a large notebook can't stall the keyboard
                // mid-keystroke while an auto-save runs.
                val newText = if (s.region == EditRegion.WHOLE_FILE) {
                    // The buffer *is* the file: nothing to open, nothing to splice —
                    // and, for a brand-new file (see loadNewWholeFile), there is
                    // nothing to open yet either.
                    savedBuffer
                } else withContext(dispatchers.default) {
                    val doc = vault.open(s.fileName) ?: return@withContext null
                    // Extreme edge case for every branch below: the region/note vanished
                    // from the file (heavy external edit) and no stored range survives;
                    // append the buffer at the end rather than lose the user's work.
                    val appendFallback = doc.text.trimEnd('\n') + "\n" + savedBuffer.trimEnd('\n') + "\n"
                    when (s.region) {
                        EditRegion.INTRO -> {
                            val range = OrgMutations.introRange(doc) ?: s.regionRange
                            if (range != null) OrgMutations.replaceLines(doc, range, savedBuffer) else appendFallback
                        }
                        EditRegion.PREFACE -> {
                            val range = OrgMutations.prefaceRange(doc) ?: s.regionRange
                            if (range != null) OrgMutations.replaceLines(doc, range, savedBuffer) else appendFallback
                        }
                        EditRegion.FILE_PROPERTIES -> {
                            val range = OrgMutations.fileDrawerRange(doc) ?: s.regionRange
                            if (range != null) OrgMutations.replaceLines(doc, range, savedBuffer) else appendFallback
                        }
                        EditRegion.HEADING_PROPERTIES, EditRegion.HEADING_LOGBOOK -> {
                            val marker = if (s.region == EditRegion.HEADING_LOGBOOK) ":LOGBOOK:" else ":PROPERTIES:"
                            val headline = doc.headlines.firstOrNull { it.lineIndex == s.lineIndex }
                            val range = headline?.let { OrgMutations.headingDrawerRange(doc, it, marker) } ?: s.regionRange
                            if (range != null) OrgMutations.replaceLines(doc, range, savedBuffer) else appendFallback
                        }
                        EditRegion.BLOCK -> {
                            val range = s.regionRange?.first?.let { OrgMutations.blockRange(doc, it) } ?: s.regionRange
                            if (range != null) OrgMutations.replaceLines(doc, range, savedBuffer) else appendFallback
                        }
                        null -> {
                            val span = ownedSpanNow(doc, s, currentRevision)
                                ?: doc.headlines.firstOrNull { it.lineIndex == s.lineIndex }
                                    ?.let { it.lineIndex until doc.subtreeEndLine(it) }
                            if (span != null) {
                                val (text, count) = OrgMutations.replaceSpan(doc, span.first, span.last + 1, savedBuffer)
                                writtenSpan = span.first until span.first + count
                                text
                            } else {
                                // Own the appended lines so the next save replaces them
                                // instead of appending another copy.
                                val start = doc.text.trimEnd('\n').split("\n").size
                                writtenSpan = start until start + savedBuffer.trimEnd('\n').split("\n").size
                                appendFallback
                            }
                        }
                        // Unreachable: handled by the outer `if` above, before this
                        // withContext block (and its vault.open) ever runs.
                        EditRegion.WHOLE_FILE -> error("WHOLE_FILE is handled before this withContext block")
                    }
                } ?: return@withWriteLock null
                vault.save(s.fileName, newText)
                newText to vault.revision(s.fileName)
            }
        }
        val (newText, newRevision) = saved ?: return false
        // Only this one file changed and we hold its new text: reindex it
        // directly instead of a full-vault list+diff (PERFORMANCE_AUDIT #1).
        sync.requestReindex(s.fileName, newText, "note saved")
        _state.update { current ->
            current.copy(
                // Still dirty if the user typed while the write was in flight:
                // those characters are only in memory, and the idle timer (keyed
                // on the buffer) will have already re-armed for them.
                dirty = current.buffer != savedBuffer,
                lineIndex = writtenSpan?.first ?: current.lineIndex,
                ownedSpan = writtenSpan ?: current.ownedSpan,
                ownedLines = writtenSpan?.let { linesIn(newText.split("\n"), it) } ?: current.ownedLines,
                staleFile = false,
                loadedRevision = newRevision,
                lastSavedAt = LocalDateTime.now(),
            )
        }
        if (explicit) {
            lastExplicitBuffer = savedBuffer
            explicitlySaved = true
            autoSavedSinceExplicit = false
        } else {
            autoSavedSinceExplicit = true
        }
        return true
    }

    /**
     * Intro attach: writes file-level `:ID: [id]` into [path] on disk (a no-op when
     * the file already has an `:ID:` or `:DIR:`). Runs under the save lock, and
     * when the file was still the revision this editor loaded, moves the editor to
     * the new revision so the next save of the Intro isn't flagged as stale.
     */

suspend fun EditorViewModel.addFileId(path: String, id: String): Boolean = saveMutex.withLock {
        val vault = vaultFlow.value ?: return@withLock false
        var before: String? = null
        var after: String? = null
        val newText = vault.withWriteLock {
            before = withContext(dispatchers.io) { vault.revision(path) }
            val doc = withContext(dispatchers.default) { vault.open(path) } ?: return@withLock false
            val owner = doc.fileOwner()
            if (owner.id != null || owner.dirProperty != null) return@withLock true
            val newText = withContext(dispatchers.default) { OrgMutations.upsertFileProperty(doc, "ID", id) }
            withContext(dispatchers.io) { vault.save(path, newText) }
            after = withContext(dispatchers.io) { vault.revision(path) }
            newText
        }
        sync.requestReindex(path, newText, "attach file id")
        _state.update { s ->
            if (s.fileName == path && s.loadedRevision == before) s.copy(loadedRevision = after) else s
        }
        true
    }

    /**
     * For attach in the single-heading editor: the file on disk and the lines the
     * buffer replaces on save (the same span [writeBuffer] uses), so owners
     * resolve against the whole file. Null for a region or whole-file editor,
     * or when the file or heading can't be found.
     */

suspend fun EditorViewModel.attachFileContext(): AttachFileContext? {
        val s = _state.value
        if (s.region != null || s.error != null || s.fileName.isEmpty()) return null
        val vault = vaultFlow.value ?: return null
        val doc = withContext(dispatchers.default) { vault.open(s.fileName) } ?: return null
        val span = ownedSpanNow(doc, s, vault.revision(s.fileName))
            ?: doc.headlines.firstOrNull { it.lineIndex == s.lineIndex }?.let { it.lineIndex until doc.subtreeEndLine(it) }
            ?: return null
        return AttachFileContext(doc.text, span)
    }

    /**
     * The file lines the edited subtree occupies in [doc] (read at [revision]),
     * or null when they can't be found for sure. Unchanged file:
     * [EditorUiState.ownedSpan], else the subtree at [EditorUiState.lineIndex].
     * Changed since load (a sync, the clock, a widget): wherever
     * [EditorUiState.ownedLines] still match, since a remembered line number may
     * now point at a different heading. Delete refuses on null; Force Save and the
     * attach context fall back to the heading at [EditorUiState.lineIndex].
     */

internal fun EditorViewModel.ownedSpanNow(doc: OrgDocument, s: EditorUiState, revision: String?): IntRange? {
        if (revision == s.loadedRevision) {
            return s.ownedSpan?.takeIf { it.first >= 0 && it.last < doc.lines.size }
                ?: doc.headlines.firstOrNull { it.lineIndex == s.lineIndex }?.let { it.lineIndex until doc.subtreeEndLine(it) }
        }
        val owned = s.ownedLines ?: return null
        val start = findLines(doc.lines, owned, s.ownedSpan?.first ?: s.lineIndex) ?: return null
        return start until start + owned.size
    }

