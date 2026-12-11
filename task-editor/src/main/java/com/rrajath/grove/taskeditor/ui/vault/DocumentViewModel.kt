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

/**
 * @param fileIndexed every file the index just took in (see [TaskEditorAppPort]):
 *   the loaded file is re-read when it shows up, so a write from elsewhere (the clock
 *   notification, the widget, a sync) isn't overwritten by this view model's next edit.
 */
class DocumentViewModel(
    internal val vaultFlow: StateFlow<Vault?>,
    private val keywordsFlow: StateFlow<OrgKeywords>,
    internal val sync: SyncTrigger,
    private val index: TaskEditorIndex,
    internal val settings: TaskEditorSettings,
    internal val dispatchers: AppDispatchers,
    internal val app: TaskEditorAppPort,
    /** [count] fresh vault-unique IDs ([com.rrajath.grove.coreorg.org.OrgIdAllocator] in the app). */
    internal val orgIds: suspend (count: Int) -> List<String> = { n -> List(n) { com.rrajath.grove.coreorg.org.newOrgId() } },
    private val clock: TaskEditorClock,
    fileIndexed: Flow<String> = emptyFlow(),
) : ViewModel() {

    internal val _state = MutableStateFlow<DocumentUiState>(DocumentUiState.Loading)
    val state: StateFlow<DocumentUiState> = _state

    private val _toast = MutableStateFlow<OutlineToast?>(null)
    val toast: StateFlow<OutlineToast?> = _toast

    internal val _snack = MutableStateFlow<OutlineSnack?>(null)
    val snack: StateFlow<OutlineSnack?> = _snack

    /**
     * Headline lines the "Move & indent" command bar is acting on; empty = not in
     * focus mode. Each command applies to every selected headline in turn.
     */
    internal val _selectedLines = MutableStateFlow<Set<Int>>(emptySet())
    val selectedLines: StateFlow<Set<Int>> = _selectedLines

    internal val refilePicker = RefilePickerController(
        scope = viewModelScope,
        vaultFlow = vaultFlow,
        index = index,
        settings = settings,
        dispatchers = dispatchers,
        app = app,
        loaded = { _state.value as? DocumentUiState.Loaded },
        showToast = ::showToast,
    )
    val refile: StateFlow<RefileUiState?> get() = refilePicker.state

    /** Tag autocomplete pool for the read-mode metadata sheet; refreshed on each [load]. */
    private val _allTags = MutableStateFlow<List<String>>(emptyList())
    val allTags: StateFlow<List<String>> = _allTags

    /**
     * Set to the line of the blank heading [withIntroHeading] just inserted, so
     * the read screen (currently showing the intro pseudo-note) can re-open it
     * as a real note. Cleared by [clearIntroPromoted] once consumed.
     */
    internal val _introPromotedLine = MutableStateFlow<Int?>(null)
    val introPromotedLine: StateFlow<Int?> = _introPromotedLine

    fun clearIntroPromoted() { _introPromotedLine.value = null }

    /**
     * Set by [setState] when a done-type keyword advanced a repeating
     * SCHEDULED/DEADLINE; Read mode flashes those chips, then calls
     * [clearRepeatAdvanced] so the flash plays once.
     */
    internal val _repeatAdvanced = MutableStateFlow<RepeatAdvance?>(null)
    val repeatAdvanced: StateFlow<RepeatAdvance?> = _repeatAdvanced

    /** Consume [repeatAdvanced] event [id]; a newer event is left alone. */
    fun clearRepeatAdvanced(id: Long) {
        if (_repeatAdvanced.value?.id == id) _repeatAdvanced.value = null
    }

    internal var eventId = 0L

    /** Toast text that isn't ours to translate, or already resolved by the screen. */
    fun showToast(message: String) = showToast(UiText.raw(message))

    fun showToast(message: UiText) {
        val t = OutlineToast(message, ++eventId)
        _toast.value = t
        viewModelScope.launch {
            delay(1900)
            if (_toast.value?.id == t.id) _toast.value = null
        }
    }

    internal fun showSnack(message: UiText) {
        val s = OutlineSnack(message, ++eventId)
        _snack.value = s
        viewModelScope.launch {
            delay(UNDO_WINDOW_MS)
            if (_snack.value?.id == s.id) _snack.value = null
        }
    }

    /** Enter focus mode with just [line] selected. */
    fun startSelection(line: Int) {
        _selectedLines.value = setOf(line)
    }

    /** Add or remove [line] from the selection; removing the last one leaves focus mode. */
    fun toggleSelected(line: Int) {
        _selectedLines.value = _selectedLines.value.let { if (line in it) it - line else it + line }
    }

    fun clearSelection() {
        _selectedLines.value = emptySet()
    }

    /** The open editor's unsaved buffer for this file, if any; see [setPendingEdit]. */
    internal val pending = DocumentPendingEditState()

    // Re-read the loaded file whenever the index takes it in, so a write from
    // elsewhere isn't undone by this view model's next edit of a stale copy.
    init {
        viewModelScope.launch {
            fileIndexed.collect { name ->
                if ((_state.value as? DocumentUiState.Loaded)?.fileName == name) load(name, refreshTags = false)
            }
        }
    }

    /**
     * Hand this view model the note editor's unsaved buffer (null when there is
     * none). [onBufferChanged] receives the new subtree text whenever a read-mode
     * mutation is folded into that buffer instead of written to disk;
     * [onPersisted] fires when a mutation reshaped the file badly enough that the
     * buffer had to go to disk with it, so the editor should let go of it.
     */
    fun setPendingEdit(
        edit: PendingEdit?,
        onBufferChanged: (String) -> Unit = {},
        onPersisted: () -> Unit = {},
    ) {
        pending.bind(edit, onBufferChanged, onPersisted)
    }

    /** Splice the editor's unsaved subtree into a freshly read [doc], if it applies to it. */
    private suspend fun withPending(fileName: String, doc: OrgDocument): OrgDocument {
        val p = pending.forFile(fileName) ?: return doc
        return withContext(dispatchers.default) {
            if (p.wholeFile) return@withContext OrgParser.parse(p.text, doc.keywords)
            val headline = doc.headlines.firstOrNull { it.lineIndex == p.lineIndex }
                ?: return@withContext doc
            if (OrgMutations.subtreeText(doc, headline) == p.text) return@withContext doc
            OrgParser.parse(OrgMutations.replaceSubtree(doc, headline, p.text), doc.keywords)
        }
    }

    /**
     * Persist a mutation's [newText] — unless the note editor is holding unsaved
     * changes to a subtree of this same file, in which case the mutation is folded
     * back into that buffer and nothing reaches disk until the user saves. Only a
     * mutation that left the subtree where the editor expects it can be buffered;
     * one that restructured the file (a refile, delete or move) is written out as
     * it stands — its text already carries the unsaved edits, so that write *is*
     * the flush, and the editor is told to let its buffer go.
     */
    /**
     * [newDoc], when the caller already parsed [newText] to compute it (nearly
     * every mutation does), is handed to [Vault.save] to prime its cache under
     * the post-write key — the next load of this file (Read mode's
     * return-from-editor reload, Outline's return from a swipe) then hits the
     * cache instead of re-reading and re-parsing the file it just wrote.
     */
    internal suspend fun saveDoc(fileName: String, newText: String, syncReason: String, newDoc: OrgDocument? = null) {
        val vault = vaultFlow.value ?: return
        val p = pending.forFile(fileName)
        if (p != null && p.wholeFile) {
            // The whole file is the buffer, so every mutation folds back into it.
            pending.fold(p, newText)
            return
        }
        if (p != null) {
            val subtree = withContext(dispatchers.default) {
                val doc = OrgParser.parse(newText, keywordsFlow.value)
                doc.headlines.firstOrNull { it.lineIndex == p.lineIndex }
                    ?.let { OrgMutations.subtreeText(doc, it) }
            }
            if (subtree != null) {
                pending.fold(p, subtree)
                return
            }
            pending.persistAndClear()
        }
        withContext(dispatchers.io) { vault.save(fileName, newText, newDoc) }
        sync.requestReindex(fileName, newText, syncReason)
    }

    /** Show an already-parsed [document] immediately, with no disk round-trip; a
     *  following [load] still refreshes it (and is a no-op if nothing changed). */
    fun show(fileName: String, document: OrgDocument) {
        dropSelectionIfChanged(fileName, document)
        _state.value = DocumentUiState.Loaded(fileName, document)
    }

    /**
     * The bulk selection is line indices into the document on screen; once the
     * file comes back from disk with different text (sync, another app), those
     * lines may name other headings, so clear it rather than let a command act
     * on the wrong ones.
     */
    private fun dropSelectionIfChanged(fileName: String, incoming: OrgDocument) {
        if (_selectedLines.value.isEmpty()) return
        val current = _state.value as? DocumentUiState.Loaded ?: return
        if (current.fileName != fileName || current.document.text == incoming.text) return
        _selectedLines.value = emptySet()
        showToast(UiText.res(R.string.outline_selection_cleared))
    }

    fun load(fileName: String, refreshTags: Boolean = true) {
        // Under the edit lock, so an edit waiting for its turn can tell the file
        // changed on disk instead of saving over that change (see [mutate]).
        viewModelScope.launch { editLock.withLock {
            val vault = vaultFlow.value
            if (vault == null) {
                _state.value = DocumentUiState.Error(UiText.res(R.string.document_no_vault))
                return@withLock
            }
            _state.value = try {
                val doc = withContext(dispatchers.io) { vault.open(fileName) }
                if (doc == null) {
                    DocumentUiState.Error(UiText.res(R.string.document_not_found, fileName))
                } else {
                    val spliced = withPending(fileName, doc)
                    // Outline rows and the Read clock chip read the clock caches in
                    // composition; fill them here so Main doesn't scan the file.
                    withContext(dispatchers.default) { spliced.warmClockCaches() }
                    val current = _state.value
                    if (current is DocumentUiState.Loaded && current.fileName == fileName && current.document === spliced) {
                        current
                    } else {
                        dropSelectionIfChanged(fileName, spliced)
                        DocumentUiState.Loaded(fileName, spliced)
                    }
                }
            } catch (e: Exception) {
                DocumentUiState.Error(e.message?.let(UiText::raw) ?: UiText.res(R.string.document_open_failed, fileName))
            }
        } }
        if (refreshTags) viewModelScope.launch {
            _allTags.value = index.allTagStrings()
                .flatMap { it.split(':') }
                .filter { it.isNotEmpty() }
                .distinct()
                .sorted()
        }
    }

    // --- org link navigation ---

    private val linkResolver = OrgLinkResolver(
        vaultFlow = vaultFlow,
        index = index,
        dispatchers = dispatchers,
        app = app,
        showToast = ::showToast,
    )

    /**
     * Resolve a tapped org link ([rawTarget] is the string between `[[ ]]`, or a
     * bare URL) against the current document, the note index, and the vault, then
     * drive the matching navigation. [currentFile] is the file the link lives in
     * (relative `file:` links resolve against its directory). An `id:`, heading,
     * or `::#custom-id` target opens Read mode of that heading via [onOpenNote];
     * a whole-file target opens that file's outline via [onOpenOutline]; an
     * external scheme is handed to the OS; anything unresolved shows a toast.
     * With attachments on, a link to a local non-org file (`attachment:`, `file:`)
     * opens that file in another app; [scopeNote] is the note on screen, whose
     * subtree is searched first for the link's owning heading.
     */
    fun openOrgLink(
        rawTarget: String,
        currentFile: String,
        onOpenNote: (NoteRef) -> Unit,
        onOpenOutline: (fileName: String) -> Unit,
        scopeNote: NoteRef? = null,
    ) {
        val doc = (_state.value as? DocumentUiState.Loaded)?.document
        viewModelScope.launch {
            // A link to a local non-org file opens it in another app. An
            // `attachment:` link that isn't there stops at a toast; a `file:` or
            // path link still gets the org resolution below (it may name a
            // notebook without its `.org`), and only its toast names the file.
            val attachment = AttachmentLink.classify(rawTarget, null)
            if (attachment != null) {
                if (linkResolver.openAttachmentLink(attachment, rawTarget, currentFile, doc, scopeNote)) return@launch
                if (attachment.base == AttachmentBase.ATTACH_DIR) {
                    showToast(missingAttachmentMessage(attachment.fileName))
                    return@launch
                }
            }
            when (val resolution = linkResolver.resolve(rawTarget, currentFile, doc)) {
                is LinkResolution.Note -> onOpenNote(resolution.ref)
                is LinkResolution.Outline -> onOpenOutline(resolution.fileName)
                is LinkResolution.External -> runCatching {
                    app.startActivity(
                        Intent(Intent.ACTION_VIEW, resolution.uri.toUri())
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                }.onFailure { showToast(UiText.res(R.string.link_open_failed, rawTarget)) }
                is LinkResolution.NotFound ->
                    showToast(missingAttachmentMessage(attachment?.fileName ?: resolution.label))
            }
        }
    }



    // --- serialized document edits ---

    /**
     * Every edit of the open document runs under this lock, one at a time, on
     * the document the previous edit published. Without it, a second tap that
     * lands while the first edit is still computing would build on the same
     * stale document, and whichever finished last would silently drop the
     * other's change.
     */
    private val editLock = Mutex()

    /** Edits asked for and not yet finished; [editTrail] is only kept while any are. */
    private var editsInFlight = 0

    /** The edits published while others were queued, oldest first; see [Mutation]. */
    private val editTrail = mutableListOf<EditStep>()

    /**
     * Run [block] as the next document edit, once every edit asked for before
     * it has finished. It sees the live state, and translates the lines it was
     * handed through those edits (see [Mutation]); when the document was
     * replaced from outside meanwhile (a sync or another app), the edit is
     * dropped with a toast rather than applied to the wrong headings.
     *
     * With [lockVault], the edit runs under the vault's write lock and first
     * re-reads the file: when the disk moved past the document on screen (a
     * clock, widget or Agenda write that wasn't reloaded yet), the disk version
     * is shown and the edit dropped with the same toast, instead of saving over
     * that write. Clock edits pass false: [ClockService] takes the lock and
     * re-reads the file itself.
     */
    internal fun mutate(
        followLines: Boolean = true,
        lockVault: Boolean = true,
        block: suspend Mutation.() -> Unit,
    ) {
        val asked = _state.value as? DocumentUiState.Loaded ?: return
        editsInFlight++
        viewModelScope.launch {
            try {
                editLock.withLock {
                    val vault = vaultFlow.value
                    if (!lockVault || vault == null) {
                        runMutation(asked, followLines, block)
                    } else {
                        vault.withWriteLock {
                            if (vault.revision(asked.fileName) == null && pending.fileName != asked.fileName) {
                                // Deleted or renamed elsewhere (a sync): saving would bring the old file back.
                                showToast(UiText.res(R.string.outline_edit_file_gone))
                            } else if (diskMovedOn(vault, asked.fileName)) {
                                showToast(UiText.res(R.string.outline_edit_stale))
                            } else {
                                val before = undoSnapshot
                                runMutation(asked, followLines, block)
                                // Still under the lock: what the files hold now is
                                // exactly what this mutation left for UNDO to find.
                                val snap = undoSnapshot
                                if (snap != null && snap !== before && snap.guard == null) {
                                    undoSnapshot = snap.copy(guard = vault.undoFilesNow(snap.files))
                                }
                            }
                        }
                    }
                }
            } finally {
                if (--editsInFlight == 0) editTrail.clear()
            }
        }
    }

    private suspend fun runMutation(
        asked: DocumentUiState.Loaded,
        followLines: Boolean,
        block: suspend Mutation.() -> Unit,
    ) {
        val live = _state.value as? DocumentUiState.Loaded
        if (live == null || live.fileName != asked.fileName) return
        val path = if (followLines) pathBetween(editTrail, asked.document, live.document) else emptyList()
        if (path == null) {
            showToast(UiText.res(R.string.outline_edit_stale))
            return
        }
        Mutation(live, path).block()
    }

    /**
     * Whether [fileName] on disk is no longer the document on screen, and if so
     * shows the disk version. Never while the editor holds an unsaved buffer for
     * the file: the screen then shows that buffer, not the disk, on purpose.
     * [Vault.open] is cached by (mtime, size), so this costs a stat.
     */
    private suspend fun diskMovedOn(vault: Vault, fileName: String): Boolean {
        if (pending.holds(fileName)) return false
        val live = _state.value as? DocumentUiState.Loaded ?: return false
        if (live.fileName != fileName) return false
        val disk = withContext(dispatchers.io) { vault.open(fileName) } ?: return false
        if (disk.text == live.document.text) return false
        dropSelectionIfChanged(fileName, disk)
        _state.value = DocumentUiState.Loaded(fileName, disk)
        return true
    }

    /**
     * Publish an edit's [after] in place of [before]. [remap] carries each
     * heading line of [before] to its line in [after] when the edit knows it
     * (moves, bulk edits); [uiRemap] is what the outline's collapsed set follows.
     */
    internal fun publish(
        fileName: String,
        before: OrgDocument,
        after: OrgDocument,
        remap: ((Int) -> Int?)? = null,
        uiRemap: ((Int) -> Int?)? = remap,
    ) {
        if (editsInFlight > 1) editTrail += EditStep(before, after, remap)
        _state.value = DocumentUiState.Loaded(fileName, after, uiRemap)
    }

    // --- structural outline operations (PRD §5.3) ---

    /**
     * Single-step undo: the pre-mutation text of every file the mutation touched.
     * [cancelOnUndo] is work the mutation deferred until its UNDO window ran out
     * (a heading delete's attachment deletion); UNDO cancels it. [guard] adds
     * what each file held right after the mutation, so UNDO can refuse when a
     * sync or another edit changed it since; [mutate] stamps it under the lock.
     */
    internal data class UndoSnapshot(
        val files: List<Pair<String, String>>,
        val cancelOnUndo: Job? = null,
        val guard: List<UndoFile>? = null,
    ) {
        constructor(undo: List<UndoFile>) : this(undo.map { it.fileName to it.before }, guard = undo)
    }

    internal var undoSnapshot: UndoSnapshot? = null

    /** Lets attach dirs follow subtrees that an edit moved into another file (experimental). */
    internal fun followAttachments(writes: List<FileRewrite>, action: FollowAction) {
        if (writes.map { it.file }.distinct().size > 1) app.attachmentFollow.filesRewritten(writes, action)
    }

    // --- clocking ---

    /** The switch and resolve dialogs this screen's clock-ins wait on; shown by `ClockDialogsHost`. */
    val clockActions = ClockActions()

    /**
     * Clock in on [headline] (`org-clock-in`), closing whatever clock runs
     * elsewhere once the switch (or resolve) dialog is answered: [fixes] and
     * [switchConfirmed] carry those answers. With no unsaved editor buffer the
     * clock goes straight to disk. With one, a heading inside it is clocked in
     * the buffer only, nothing is saved, and the editor picks the change up;
     * clocks running in other files are still closed on disk. Runs as a
     * [mutate] edit, so it lands after any edit asked for before it.
     */
    fun clockIn(headline: OrgHeadline, fixes: Map<ClockId, ClockFix> = emptyMap(), switchConfirmed: Boolean = false) {
        // ClockService takes the vault's write lock itself.
        mutate(lockVault = false) {
            val h = this.headline(headline) ?: return@mutate
            val region = pendingRegion(loaded, h)
            val result = if (region != null) {
                clock.clockInBuffer(loaded.fileName, region.doc, h.lineIndex - region.offset, fixes, switchConfirmed)
            } else {
                clock.clockIn(loaded.fileName, h.lineIndex, pendingBase(loaded), fixes, switchConfirmed)
            }
            if (clockActions.offer(result, h.title) { f, confirmed -> clockIn(headline, f, confirmed) }) return@mutate
            applyClockResult(loaded, result, ClockAction.IN, region)
        }
    }

    /** Clock out [headline]'s running clock (`org-clock-out`); in the editor's buffer when it holds the heading. */
    fun clockOut(headline: OrgHeadline) {
        mutate(lockVault = false) {
            val h = this.headline(headline) ?: return@mutate
            val running = runningClockOf(loaded, h) ?: return@mutate
            val region = pendingRegion(loaded, h)
            val result = if (region != null) {
                ClockActions.bufferResult(clock.clockOutBuffer(region.doc, h.lineIndex - region.offset))
            } else {
                clock.clockOut(running, base = pendingBase(loaded))
            }
            val minutes = when (result) {
                is ClockResult.Done -> result.buffer?.let { ClockActions.loggedMinutes(it, loaded.document.keywords, running.start) }
                    ?: ClockActions.loggedMinutes(result.writes.firstOrNull { it.fileName == loaded.fileName }?.doc, running.start)
                else -> null
            }
            applyClockResult(loaded, result, ClockAction.OUT, region, minutes)
        }
    }

    /** Cancel [headline]'s running clock (`org-clock-cancel`): nothing is logged. */
    fun cancelClock(headline: OrgHeadline) {
        mutate(lockVault = false) {
            val h = this.headline(headline) ?: return@mutate
            val running = runningClockOf(loaded, h) ?: return@mutate
            val region = pendingRegion(loaded, h)
            val result = if (region != null) {
                ClockActions.bufferResult(clock.cancelBuffer(region.doc, h.lineIndex - region.offset))
            } else {
                clock.cancel(running, base = pendingBase(loaded))
            }
            applyClockResult(loaded, result, ClockAction.CANCEL, region)
        }
    }

    private fun runningClockOf(loaded: DocumentUiState.Loaded, headline: OrgHeadline): RunningClock? {
        val open = loaded.document.runningClock(headline)?.start ?: return null
        return RunningClock(ClockId(loaded.fileName, open), headline.lineIndex, headline.title, headline.keyword)
    }

    /** The loaded document when it carries the editor's unsaved buffer, so a clock write keeps it. */
    private fun pendingBase(loaded: DocumentUiState.Loaded): OrgDocument? =
        loaded.document.takeIf { pending.holds(loaded.fileName) }

    /** The editor's unsaved buffer of this file, parsed, starting at line [offset] of the loaded document. */
    private class PendingRegion(val edit: PendingEdit, val doc: OrgDocument, val offset: Int)

    /**
     * The editor's buffer when it holds [h] (Read mode over unsaved edits), so a
     * clock action on [h] changes the buffer instead of the file; null otherwise.
     * The loaded document is the file with that buffer spliced in at
     * [PendingEdit.lineIndex], so [h]'s line maps into the buffer by that offset.
     */
    private suspend fun pendingRegion(loaded: DocumentUiState.Loaded, h: OrgHeadline): PendingRegion? {
        val p = pending.forFile(loaded.fileName) ?: return null
        val doc = withContext(dispatchers.default) { OrgParser.parse(p.text, loaded.document.keywords) }
        val offset = if (p.wholeFile) 0 else p.lineIndex
        val inBuffer = doc.headlines.any { it.lineIndex == h.lineIndex - offset && it.title == h.title }
        return if (inBuffer) PendingRegion(p, doc, offset) else null
    }

    private suspend fun applyClockResult(
        loaded: DocumentUiState.Loaded,
        result: ClockResult,
        action: ClockAction,
        region: PendingRegion? = null,
        minutes: Int? = null,
    ) {
        val message = ClockActions.message(action, result, minutes) ?: return
        when (result) {
            is ClockResult.Done -> {
                val buffer = result.buffer
                if (region != null && buffer != null) {
                    // Into the editor's buffer only: it saves it, and its own
                    // undo covers it, so no Undo here (ours would drop the buffer).
                    pending.fold(region.edit, buffer)
                    val spliced = withContext(dispatchers.default) {
                        val text = if (region.edit.wholeFile) {
                            buffer
                        } else {
                            loaded.document.headlineAtLine(region.offset)
                                ?.let { OrgMutations.replaceSubtree(loaded.document, it, buffer) }
                        }
                        text?.let { OrgParser.parse(it, loaded.document.keywords) }
                    }
                    spliced?.let { publish(loaded.fileName, loaded.document, it) }
                    undoSnapshot = null
                    showToast(message)
                    return
                }
                result.writes.firstOrNull { it.fileName == loaded.fileName }?.let { write ->
                    if (pending.holds(loaded.fileName)) {
                        // The buffer went to disk with the clock line; the editor lets it go.
                        pending.persistAndClear()
                    }
                    // A switch can close a clock above this heading too, moving it.
                    publish(loaded.fileName, loaded.document, write.doc, headingRemap(loaded.document, write.doc))
                }
                undoSnapshot = UndoSnapshot(ClockActions.undoFiles(result))
                showSnack(message)
            }
            ClockResult.NotFound -> {
                showToast(message)
                load(loaded.fileName, refreshTags = false)
            }
            else -> showToast(message)
        }
    }

    /** Outline swipe "Note" action: org's C-c C-z, logged into the LOGBOOK drawer. */
    fun addNote(headline: OrgHeadline, note: String) {
        vaultFlow.value ?: return
        if (note.isBlank()) return
        mutate {
            val headline = this.headline(headline) ?: return@mutate
            val (newText, newDoc) = withContext(dispatchers.default) {
                val now = LocalDateTime.now()
                val stamp = OrgTimestamp(
                    now.toLocalDate(),
                    time = now.toLocalTime().withSecond(0).withNano(0),
                    active = false,
                )
                val text = OrgMutations.appendLogbookNote(loaded.document, headline, note.trim(), stamp)
                text to OrgParser.parse(text, loaded.document.keywords)
            }
            publish(loaded.fileName, loaded.document, newDoc)
            saveDoc(loaded.fileName, newText, "note added", newDoc)
            showToast(UiText.res(R.string.metadata_toast_note_added))
        }
    }

    companion object {
        /** How long the UNDO snackbar stays up (design spec ~4.2 s); deferred work waits this long. */
        const val UNDO_WINDOW_MS = 4200L
    }
}
