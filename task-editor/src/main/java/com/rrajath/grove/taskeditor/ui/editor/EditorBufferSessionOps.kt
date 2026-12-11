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

fun EditorViewModel.load(ref: NoteRef) {
        // Republished as loading first so a re-load (the stale-file banner's
        // "Reload") is a visible false→true→false transition: that edge is what
        // makes the editor screen re-seed its text field from the fresh buffer.
        _state.update { it.copy(loading = true, error = null) }
        viewModelScope.launch {
            val vault = vaultFlow.value ?: run {
                _state.value = EditorUiState(loading = false, error = UiText.res(R.string.editor_error_no_vault))
                return@launch
            }
            val doc = withContext(dispatchers.io) { vault.open(ref.fileName) } ?: run {
                _state.value = EditorUiState(loading = false, error = UiText.res(R.string.editor_error_file_not_found, ref.fileName))
                return@launch
            }
            // Resolve by customId first (survives an external edit shifting ref.lineIndex);
            // headline.lineIndex below is then the current, correct line, not ref's possibly
            // stale snapshot — every later lookup in this session (save, delete, keyword
            // change) keys off state.lineIndex, so this is where drift gets healed.
            val headline = doc.headlineFor(ref) ?: run {
                _state.value = EditorUiState(loading = false, error = UiText.res(R.string.editor_error_note_not_found))
                return@launch
            }
            val tags = index.allTagStrings()
                .flatMap { it.split(':') }
                .filter { it.isNotEmpty() }
                .distinct()
                .sorted()
                .toImmutableList()
            setAttachBaseline(ref.fileName, doc)
            startExplicitBaseline(OrgMutations.subtreeText(doc, headline))
            _state.value = EditorUiState(
                loading = false,
                fileName = ref.fileName,
                lineIndex = headline.lineIndex,
                buffer = OrgMutations.subtreeText(doc, headline),
                ownedSpan = headline.lineIndex until doc.subtreeEndLine(headline),
                ownedLines = linesIn(doc.lines, headline.lineIndex until doc.subtreeEndLine(headline)),
                loadedRevision = vault.revision(ref.fileName),
                loadRevision = _state.value.loadRevision + 1,
                keywords = keywords.value,
                allTags = tags,
            )
        }
    }

    /**
     * Loads a scoped [region] of [fileName] for the intro / preface / drawer editors, opened
     * via a double-tap on the matching section. Unlike [load] there may be no headline subtree
     * to anchor to: [writeBuffer] detects [EditorUiState.region] and splices the buffer back
     * over the region's line range via [OrgMutations.replaceLines] instead.
     *
     * [noteId] is the encoded [NoteRef] of the owning headline, required for the HEADING_*
     * regions and ignored otherwise.
     */

fun EditorViewModel.loadRegion(fileName: String, noteId: String?, region: EditRegion, blockLine: Int = -1) {
        _state.update { it.copy(loading = true, error = null) }
        viewModelScope.launch {
            val vault = vaultFlow.value ?: run {
                _state.value = EditorUiState(loading = false, error = UiText.res(R.string.editor_error_no_vault))
                return@launch
            }
            val doc = withContext(dispatchers.io) { vault.open(fileName) } ?: run {
                _state.value = EditorUiState(loading = false, error = UiText.res(R.string.editor_error_file_not_found, fileName))
                return@launch
            }
            var lineIndex = 0
            val (buffer, range) = when (region) {
                EditRegion.INTRO -> {
                    val r = OrgMutations.introRange(doc) ?: run {
                        _state.value = EditorUiState(loading = false, error = UiText.res(R.string.editor_error_note_gone))
                        return@launch
                    }
                    OrgMutations.regionText(doc, r) to r
                }
                EditRegion.PREFACE -> {
                    val r = OrgMutations.prefaceRange(doc) ?: run {
                        _state.value = EditorUiState(loading = false, error = UiText.res(R.string.editor_error_no_preface))
                        return@launch
                    }
                    OrgMutations.regionText(doc, r) to r
                }
                EditRegion.FILE_PROPERTIES -> {
                    val r = OrgMutations.fileDrawerRange(doc) ?: run {
                        _state.value = EditorUiState(loading = false, error = UiText.res(R.string.editor_error_no_file_drawer))
                        return@launch
                    }
                    OrgMutations.regionText(doc, r) to r
                }
                EditRegion.HEADING_PROPERTIES, EditRegion.HEADING_LOGBOOK -> {
                    val ref = noteId?.let { NoteRef.decode(it) } ?: run {
                        _state.value = EditorUiState(loading = false, error = UiText.res(R.string.editor_error_note_not_found))
                        return@launch
                    }
                    val headline = doc.headlineFor(ref) ?: run {
                        _state.value = EditorUiState(loading = false, error = UiText.res(R.string.editor_error_note_not_found))
                        return@launch
                    }
                    val marker = if (region == EditRegion.HEADING_LOGBOOK) ":LOGBOOK:" else ":PROPERTIES:"
                    val r = OrgMutations.headingDrawerRange(doc, headline, marker) ?: run {
                        _state.value = EditorUiState(loading = false, error = UiText.res(R.string.editor_error_drawer_gone))
                        return@launch
                    }
                    lineIndex = headline.lineIndex
                    OrgMutations.regionText(doc, r) to r
                }
                EditRegion.BLOCK -> {
                    val r = OrgMutations.blockRange(doc, blockLine) ?: run {
                        _state.value = EditorUiState(loading = false, error = UiText.res(R.string.editor_error_block_gone))
                        return@launch
                    }
                    OrgMutations.regionText(doc, r) to r
                }
                // The whole buffer, exactly as on disk; the range is informational
                // only (writeBuffer replaces the file rather than splicing a range).
                EditRegion.WHOLE_FILE -> doc.text to doc.lines.indices
            }
            setAttachBaseline(fileName, doc)
            startExplicitBaseline(buffer)
            _state.value = EditorUiState(
                loading = false,
                fileName = fileName,
                lineIndex = lineIndex,
                region = region,
                regionRange = range,
                buffer = buffer,
                loadedRevision = vault.revision(fileName),
                loadRevision = _state.value.loadRevision + 1,
                keywords = keywords.value,
            )
        }
    }

    /**
     * Seed a brand-new whole-file editing session for [fileName], which does not
     * exist on disk yet, with [seedText] and a cursor at [cursor]. Starts clean
     * (not dirty): the seed is just a template, not something the user asked to
     * save, so nothing should hit disk -- and the idle auto-save timer shouldn't
     * even start -- until [onBufferChange] reports a real edit. The first [save]
     * (auto or manual) after that creates the file — see [writeBuffer]'s
     * WHOLE_FILE branch, which no longer requires [Vault.open] to succeed.
     */

fun EditorViewModel.loadNewWholeFile(fileName: String, seedText: String, cursor: Int) {
        attachBaseline = emptyList()
        attachBaselineFile = fileName
        startExplicitBaseline(null)
        _state.value = EditorUiState(
            loading = false,
            fileName = fileName,
            lineIndex = 0,
            region = EditRegion.WHOLE_FILE,
            regionRange = IntRange.EMPTY,
            buffer = seedText,
            cursor = cursor,
            loadedRevision = null,
            keywords = keywords.value,
            dirty = false,
        )
    }

    /**
     * Drop the current session without saving, back to a fresh not-yet-loaded state.
     * For a screen that reuses this ViewModel across files (Dailies switches days in
     * place): without it, a buffer the user chose to discard would stay dirty and the
     * idle auto-save below would still write it 5s later.
     */

internal fun EditorViewModel.bufferHeadline(): Pair<OrgDocument, OrgHeadline>? {
        val buffer = _state.value.buffer
        val keywords = _state.value.keywords
        if (buffer == parsedBuffer && keywords == parsedKeywords) return parsedResult
        val doc = OrgParser.parse(buffer, keywords)
        val result = doc.headlines.firstOrNull()?.let { doc to it }
        parsedBuffer = buffer
        parsedKeywords = keywords
        parsedResult = result
        return result
    }


internal fun EditorViewModel.mutateBuffer(block: (OrgDocument, OrgHeadline) -> String) {
        val (doc, h) = bufferHeadline() ?: return
        _state.update {
            it.copy(buffer = block(doc, h), dirty = true, bufferRevision = it.bufferRevision + 1)
        }
    }

    /**
     * Metadata sheet's state chips: routes through [OrgMutations.changeKeyword] so
     * picking a plain (non-done) keyword away from a done state also clears the
     * stale CLOSED stamp, the same as `OrgMutations.reopen`.
     *
     * Picking a done-type keyword may auto-archive (Settings § Notes), which needs the
     * vault and Settings and so can't stay inside the synchronous [mutateBuffer] path
     * every other chip uses; it flushes the buffer to disk first (auto-archive resolves
     * against the on-disk file, not the in-memory buffer) and, on a successful archive,
     * repoints [EditorUiState.fileName]/[EditorUiState.lineIndex] at the note's new
     * location so editing continues transparently.
     */

fun EditorViewModel.changeKeyword(keyword: String?) {
        val (bufDoc, bufHeadline) = bufferHeadline() ?: return
        if (bufHeadline.keyword == keyword) return
        val maybeArchives = keyword != null && bufDoc.keywords.isDone(keyword)
        if (!maybeArchives) {
            mutateBuffer { d, h -> OrgMutations.changeKeyword(d, h, keyword, d.keywords, LocalDateTime.now()) }
            return
        }
        viewModelScope.launch {
            val vault = vaultFlow.value
            if (vault == null) {
                mutateBuffer { d, h -> OrgMutations.changeKeyword(d, h, keyword, d.keywords, LocalDateTime.now()) }
                return@launch
            }
            saveMutex.withLock { writeBuffer(force = true, explicit = false) }
            val s = _state.value
            val currentSettings = settings.settings.first()
            val outcome = withContext(dispatchers.io) {
                vault.withWriteLock {
                    val doc = vault.open(s.fileName)
                    val headline = doc?.headlines?.firstOrNull { it.lineIndex == s.lineIndex }
                    if (doc == null || headline == null) return@withWriteLock null
                    when (
                        val result = AutoArchive.apply(vault, currentSettings, doc, s.fileName, headline, keyword, LocalDateTime.now())
                    ) {
                        is StateChangeResult.Plain -> {
                            vault.save(s.fileName, result.text)
                            Triple(doc, headline, result to vault.revision(s.fileName))
                        }
                        is StateChangeResult.Archived -> {
                            vault.save(s.fileName, result.sourceText)
                            if (result.destFile != s.fileName) {
                                vault.save(result.destFile, result.destText)
                            }
                            Triple(doc, headline, result to vault.revision(result.destFile))
                        }
                    }
                }
            }
            if (outcome == null) {
                mutateBuffer { d, h -> OrgMutations.changeKeyword(d, h, keyword, d.keywords, LocalDateTime.now()) }
                return@launch
            }
            val (doc, headline, resultAndRev) = outcome
            val (result, revision) = resultAndRev
            when (result) {
                is StateChangeResult.Plain -> {
                    sync.requestReindex(s.fileName, result.text, "note state set")
                    val newHeadline = result.doc.headlines.firstOrNull { it.lineIndex == s.lineIndex }
                    _state.update {
                        it.copy(
                            buffer = newHeadline?.let { h -> OrgMutations.subtreeText(result.doc, h) } ?: it.buffer,
                            ownedSpan = newHeadline?.let { h -> h.lineIndex until result.doc.subtreeEndLine(h) },
                            ownedLines = newHeadline?.let { h -> linesIn(result.doc.lines, h.lineIndex until result.doc.subtreeEndLine(h)) },
                            dirty = false,
                            loadedRevision = revision,
                            bufferRevision = it.bufferRevision + 1,
                        )
                    }
                    // A recurring task keeps its keyword and just moves its date, so say where it went.
                    val next = newHeadline?.let { nextRepeatOccurrence(headline, it) }
                    if (next != null) {
                        archiveUndo = ArchiveUndo(
                            files = listOf(UndoFile(s.fileName, doc.text, result.text)),
                            fileName = s.fileName,
                            lineIndex = s.lineIndex,
                            buffer = s.buffer,
                            ownedSpan = s.ownedSpan,
                            ownedLines = s.ownedLines,
                        )
                        showSnack(markedDoneMessage(next, LocalDate.now()))
                    }
                }
                is StateChangeResult.Archived -> {
                    archiveUndo = ArchiveUndo(
                        files = if (result.sourceFile == result.destFile) {
                            listOf(UndoFile(result.sourceFile, doc.text, result.sourceText))
                        } else {
                            listOf(
                                UndoFile(s.fileName, doc.text, result.sourceText),
                                UndoFile(result.destFile, result.destTextBefore, result.destText),
                            )
                        },
                        fileName = s.fileName,
                        lineIndex = s.lineIndex,
                        buffer = s.buffer,
                        ownedSpan = s.ownedSpan,
                        ownedLines = s.ownedLines,
                    )
                    sync.requestReindex(s.fileName, result.sourceText, "note state set")
                    if (result.destFile != s.fileName) {
                        sync.requestReindex(result.destFile, result.destText, "note state set")
                        attachFollow.filesRewritten(
                            listOf(
                                FileRewrite(s.fileName, doc.text, result.sourceText),
                                FileRewrite(result.destFile, result.destTextBefore, result.destText),
                            ),
                            FollowAction.Archived,
                        )
                    }
                    val destDoc = OrgParser.parse(result.destText, doc.keywords)
                    val destHeadline = destDoc.headlines.firstOrNull { it.lineIndex == result.destLineIndex }
                    _state.update {
                        it.copy(
                            fileName = result.destFile,
                            lineIndex = result.destLineIndex,
                            buffer = destHeadline?.let { h -> OrgMutations.subtreeText(destDoc, h) } ?: it.buffer,
                            ownedSpan = destHeadline?.let { h -> h.lineIndex until destDoc.subtreeEndLine(h) },
                            ownedLines = destHeadline?.let { h -> linesIn(destDoc.lines, h.lineIndex until destDoc.subtreeEndLine(h)) },
                            dirty = false,
                            loadedRevision = revision,
                            bufferRevision = it.bufferRevision + 1,
                        )
                    }
                    showSnack(UiText.res(R.string.snack_marked_done_refiled, result.label))
                }
            }
        }
    }

fun EditorViewModel.addNote(note: String) {
        if (note.isBlank()) return
        val now = LocalDateTime.now()
        val stamp = OrgTimestamp(now.toLocalDate(), time = now.toLocalTime().withSecond(0).withNano(0), active = false)
        mutateBuffer { d, h -> OrgMutations.appendLogbookNote(d, h, note.trim(), stamp) }
    }

    // --- clocking (buffer only) ---
    // The action flow (dialogs, buffer patching) lives in EditorClockController;
    // onClockWrites stays here because it takes the save lock and rebases the
    // editor's own span.


internal fun EditorViewModel.applyClockBuffer(from: String, result: ClockResult, action: ClockAction, minutes: Int? = null) {
        val buffer = (result as? ClockResult.Done)?.buffer
        var applied = buffer == null
        if (buffer != null) {
            _state.update {
                if (it.buffer != from) return@update it
                applied = true
                if (buffer == from) it else it.copy(buffer = buffer, dirty = true, bufferRevision = it.bufferRevision + 1)
            }
        }
        val message = if (applied) ClockActions.message(action, result, minutes) else ClockActions.message(action, ClockResult.NotFound)
        message?.let(editorClock::emitMessage)
    }

    /**
     * A clock action saved [writes]. When one is this subtree editor's file, at
     * the revision it loaded, and missed the lines it owns, the editor moves to
     * the new revision (shifting its span when lines landed above it), so the
     * next save splices in cleanly instead of asking to reload. A write that hit
     * its lines leaves it on the old revision, and the save asks as before.
     */

internal suspend fun EditorViewModel.onClockWrites(writes: List<FileWrite>) = saveMutex.withLock {
        val s = _state.value
        if (s.region != null || s.error != null) return@withLock
        val w = writes.firstOrNull { it.fileName == s.fileName } ?: return@withLock
        if (w.revisionBefore == null || w.revisionBefore != s.loadedRevision) return@withLock
        val before = w.before.split("\n")
        val span = s.ownedSpan ?: OrgParser.parse(w.before, s.keywords).let { d ->
            d.headlines.firstOrNull { it.lineIndex == s.lineIndex }?.let { it.lineIndex until d.subtreeEndLine(it) }
        } ?: return@withLock
        val moved = rebaseSpanAfterWrite(before, w.after.split("\n"), span) ?: return@withLock
        _state.update { cur ->
            if (cur.fileName != s.fileName || cur.loadedRevision != w.revisionBefore) return@update cur
            cur.copy(
                loadedRevision = w.revisionAfter,
                ownedSpan = cur.ownedSpan?.let { moved },
                lineIndex = if (cur.lineIndex >= 0) cur.lineIndex + (moved.first - span.first) else cur.lineIndex,
            )
        }
    }

    /** Metadata sheet's "Generate org-id": writes a fresh `:ID:` into the heading's PROPERTIES drawer. */

fun EditorViewModel.generateId() {
        viewModelScope.launch {
            val id = orgIds()
            mutateBuffer { d, h -> OrgMutations.upsertProperty(d, h, "ID", id) }
        }
    }

    /**
     * Write the buffer back into the file. Refuses (sets [EditorUiState.staleFile])
     * if the file changed on disk since load, unless [force].
     *
     * A save runs concurrently with typing (idle auto-save fires on a timer, and
     * the write itself is slow SAF I/O), so it must never publish a snapshot of
     * the state it captured when it started: doing so would rewind the buffer
     * to the pre-save text and drop whatever was typed in between. Every write
     * back into [_state] therefore goes through `update`, touching only the
     * fields this save actually owns, and [dirty] is recomputed by comparing the
     * text that reached disk against the text the buffer holds *now*.
     *
     * [explicit] (Save, the leave paths) also checks for attach dirs a `:DIR:`
     * edit moved, even when nothing is dirty; the idle auto-save passes false.
     */
