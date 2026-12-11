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

/**
 * Which scoped region of a file an [EditorViewModel] session is editing, if not a
 * headline subtree. [WHOLE_FILE] is the degenerate region covering every line: the
 * buffer is the file, written back verbatim (the whole-file editor behind `Routes.FILE`).
 */

// The clock service and ProcessLifecycleOwner are app-scoped singletons, not
// Activity/View contexts, so holding them in this ViewModel is safe.
@SuppressLint("StaticFieldLeak") // i18n: lint suppression id, not UI text
class EditorViewModel(
    internal val vaultFlow: StateFlow<Vault?>,
    internal val sync: SyncTrigger,
    internal val index: TaskEditorIndex,
    internal val settings: SettingsSource,
    internal val keywords: StateFlow<OrgKeywords>,
    internal val dispatchers: AppDispatchers,
    internal val attachFollow: AttachmentFollow = AttachmentFollow.None,
    internal val attachDirMoves: AttachDirMoves = AttachDirMoves.None,
    internal val attachmentLifecycle: () -> AttachmentLifecycle? = { null },
    /** A fresh vault-unique `:ID:` ([com.rrajath.grove.coreorg.org.OrgIdAllocator] in the app). */
    internal val orgIds: suspend () -> String = { newOrgId() },
    /** Clocking in the buffer; null leaves the editor without clock actions. */
    // App-scoped ClockService (GroveApplication owns it), not an Activity context.
    internal val clock: TaskEditorClock? = null,
    /**
     * The app's process lifecycle ([androidx.lifecycle.ProcessLifecycleOwner] in
     * the app): its ON_STOP writes a dirty buffer, see [saveOnBackground]. Null
     * leaves only the idle auto-save.
     */
    // App-scoped ProcessLifecycleOwner, not an Activity/View context.
    internal val appLifecycle: Lifecycle? = null,
) : ViewModel() {

    internal val _state = MutableStateFlow(EditorUiState())
    val state: StateFlow<EditorUiState> = _state

    /** Serializes writes so an idle auto-save and an explicit save can't race. */
    internal val saveMutex = Mutex()

    /**
     * Attach owners (`:ID:` / `:DIR:`) of [attachBaselineFile] as of the last
     * explicit save (or the load), plus owners an attach just gave an `:ID:`.
     * An explicit save compares the file against it to find attach dirs a
     * `:DIR:` edit moved; idle auto-saves don't, so a half-typed `:DIR:` never
     * moves anything.
     */
    internal var attachBaseline: List<AttachOwner> = emptyList()
    internal var attachBaselineFile: String? = null

    /**
     * The buffer as of the load or the last explicit save: what Discard puts
     * back when an idle auto-save (or a keyword change) wrote since. Null for a
     * brand-new whole file, which had nothing on disk to go back to.
     */
    internal var lastExplicitBuffer: String? = null
    internal var autoSavedSinceExplicit = false

    /** True once an explicit save went through in this session. */
    internal var explicitlySaved = false

    internal val _attachDirNotice = MutableStateFlow<AttachDirNotice?>(null)
    /** Attach dirs an explicit save moved (or orphaned), waiting for the user's OK. */
    val attachDirNotice: StateFlow<AttachDirNotice?> = _attachDirNotice

    internal val _snack = MutableStateFlow<OutlineSnack?>(null)
    val snack: StateFlow<OutlineSnack?> = _snack
    internal var eventId = 0L

    /** Everything needed to put the buffer back where [changeKeyword]'s auto-archive found it. */
    internal var archiveUndo: ArchiveUndo? = null

    // Idle auto-save (Settings § Notes → Auto-save notes): waits for a 5s pause
    // after an edit, then saves if the buffer is still dirty. Lives here instead
    // of a per-screen `LaunchedEffect(state.buffer, autoSaveNotes)` so typing
    // doesn't restart a Compose effect on every keystroke (PERFORMANCE_AUDIT
    // 2026-09-16 C3); EditNoteScreen and EditRegionScreen share this ViewModel
    // class, so one collector covers both the subtree and scoped-region editors.
    init {
        viewModelScope.launch {
            state
                .map { it.buffer to it.dirty }
                .distinctUntilChanged()
                .collectLatest { (_, dirty) ->
                    if (!dirty) return@collectLatest
                    delay(5_000)
                    if (settings.settings.first().autoSaveNotes) save(explicit = false)
                }
        }
    }

    // Watched at the process level, not per screen: the buffer outlives Edit mode
    // (the NOTE and FILE routes and Dailies hoist this view model so Read can
    // render it), so no one screen is on top whenever it is dirty.
    private val backgroundObserver = LifecycleEventObserver { _, event ->
        if (event == Lifecycle.Event.ON_STOP) saveOnBackground()
    }

    init {
        appLifecycle?.addObserver(backgroundObserver)
    }

    override fun onCleared() {
        appLifecycle?.removeObserver(backgroundObserver)
    }

    // A clock write elsewhere in this file (another heading's clock closed from
    // here, the notification, the sidebar) would otherwise make the next save
    // ask to reload; when it missed the lines this buffer owns, move onto it.
    init {
        clock?.let { service ->
            viewModelScope.launch { service.writes.collect { onClockWrites(it) } }
        }
    }

    internal fun showSnack(message: UiText, undoable: Boolean = true) {
        val s = OutlineSnack(message, ++eventId, undoable)
        _snack.value = s
        viewModelScope.launch {
            delay(4200)
            if (_snack.value?.id == s.id) _snack.value = null
        }
    }

    /** Reverts the auto-archive move (state change + refile) from the most recent [changeKeyword]. */
    fun reset() {
        attachBaseline = emptyList()
        attachBaselineFile = null
        startExplicitBaseline(null)
        _state.value = EditorUiState()
    }

    /** The text field reporting the user's own typing; never echoed back to it. */
    fun onBufferChange(text: String) {
        _state.update { it.copy(buffer = text, dirty = true) }
    }

    /**
     * Read mode folded one of its own mutations (a checkbox tap, a metadata-sheet
     * edit) into this still-unsaved buffer rather than writing the file. Bumps
     * [EditorUiState.bufferRevision] so the editor field picks the text up the next
     * time it composes; the buffer stays dirty, since nothing reached disk.
     */
    fun onBufferChangedExternally(text: String) {
        _state.update {
            if (it.buffer == text) it
            else it.copy(buffer = text, dirty = true, bufferRevision = it.bufferRevision + 1)
        }
    }

    /**
     * A read-mode mutation restructured the file and carried this buffer to disk
     * with it (see `DocumentViewModel.saveDoc`). The buffer is now what the file
     * holds, so clear [EditorUiState.dirty] rather than let a later save write a
     * stale subtree back over the result.
     */
    fun onBufferPersistedElsewhere() {
        viewModelScope.launch {
            val fileName = _state.value.fileName
            val revision = vaultFlow.value?.revision(fileName)
            // The mutation may have moved the buffer's lines; fall back to the subtree.
            _state.update { it.copy(dirty = false, loadedRevision = revision, ownedSpan = null, ownedLines = null) }
        }
    }

    // Memoize the most recent parse so repeated currentHeadline reads and the
    // metadata mutations don't re-parse the same buffer over and over.
    internal var parsedBuffer: String? = null
    internal var parsedKeywords: OrgKeywords? = null
    internal var parsedResult: Pair<OrgDocument, OrgHeadline>? = null

    /** Parse the buffer alone; its first headline is the note being edited. */
    val currentHeadline: OrgHeadline?
        get() = bufferHeadline()?.second

    /** Metadata-sheet edits: rewrite the buffer outside the text field, and bump
     *  [EditorUiState.bufferRevision] so the screen mirrors it into the field. */
    fun setPriority(priority: Char?) = mutateBuffer { d, h -> OrgMutations.setPriority(d, h, priority) }
    fun setTags(tags: List<String>) = mutateBuffer { d, h -> OrgMutations.setTags(d, h, tags) }
    fun setScheduled(ts: OrgTimestamp?) = mutateBuffer { d, h -> OrgMutations.setScheduled(d, h, ts) }
    fun setDeadline(ts: OrgTimestamp?) = mutateBuffer { d, h -> OrgMutations.setDeadline(d, h, ts) }

    /** Planning dates + the dedicated active line in one edit: what the Dates screen commits. */
    fun setPlanningDates(
        scheduled: OrgTimestamp?,
        deadline: OrgTimestamp?,
        active: List<OrgTimestamp>,
    ) = mutateBuffer { d, h -> OrgMutations.setPlanningAndActiveTimestamps(d, h, scheduled, deadline, active) }

    /** Metadata sheet's "Add note": org's C-c C-z, logged into the LOGBOOK drawer. */
    internal val editorClock = EditorClockController(
        clock = clock,
        scope = viewModelScope,
        bufferHeadline = { bufferHeadline() },
        currentFileName = { _state.value.fileName },
        applyBuffer = { from, result, action, minutes -> applyClockBuffer(from, result, action, minutes) },
        onWrites = { onClockWrites(it) },
    )

    /** The switch and resolve dialogs a clock-in from this buffer waits on; shown by `ClockDialogsHost`. */
    val clockActions: ClockActions get() = editorClock.actions

    /** What to tell the user after a clock action, shown as a toast (an Undo here would have nothing to undo). */
    val clockMessages: SharedFlow<UiText> get() = editorClock.messages

    /** The buffer's parsed document and heading the clock strip shows, or null when clocking is off. */
    val clockTarget: Pair<OrgDocument, OrgHeadline>?
        get() = if (clock == null) null else bufferHeadline()

    fun clockIn(fixes: Map<ClockId, ClockFix> = emptyMap(), switchConfirmed: Boolean = false) =
        editorClock.clockIn(fixes, switchConfirmed)

    fun clockOut() = editorClock.clockOut()

    fun cancelClock() = editorClock.cancelClock()

    /**
     * Put a clock action's buffer into the field, when the buffer is still the
     * [from] it was computed on (a keystroke in between would be lost otherwise).
     */
    fun saveOnBackground() = save(explicit = false)

    /** A fresh session: [buffer] is what's on disk, nothing auto-saved yet. */
    internal fun startExplicitBaseline(buffer: String?) {
        lastExplicitBuffer = buffer
        autoSavedSinceExplicit = false
        explicitlySaved = false
    }

    /**
     * Discard: drop the unsaved buffer and, when an auto-save wrote since the
     * load or the last explicit save, write that state back so nothing the user
     * discarded (a `:DIR:` edit included) stays on disk. If the file changed
     * underneath (the stale case) it's left alone. Then runs [then].
     */
    fun dismissStale() {
        _state.update { it.copy(staleFile = false) }
    }

    fun isCurrentHeadingBlank(): Boolean = currentHeadline?.title.isNullOrBlank()

    /** True when the edited heading has any non-blank line after its title. */
    fun currentHeadingHasBody(): Boolean =
        _state.value.buffer.lineSequence().drop(1).any { it.isNotBlank() }

    /**
     * Attachment folders owned by the edited subtree on disk, for the Delete
     * confirmation sheet. Empty when attachments are off or none exist.
     */
    private val linkPickerController = LinkPickerController(
        scope = viewModelScope,
        vaultFlow = vaultFlow,
        index = index,
        dispatchers = dispatchers,
        notify = ::showSnack,
    )

    val linkPicker: StateFlow<LinkPickerUiState?> get() = linkPickerController.state

    val propertyKeyCounts: StateFlow<Map<String, Int>> get() = linkPickerController.propertyKeyCounts

    fun loadPropertyKeyCounts() = linkPickerController.loadPropertyKeyCounts()

    fun startLinkPicker() = linkPickerController.start()

    fun linkPickerQueryChange(query: String) = linkPickerController.queryChange(query)

    fun linkPickerPickNotebook(fileName: String) = linkPickerController.pickNotebook(fileName)

    fun linkPickerDrillInto(line: Int) = linkPickerController.drillInto(line)

    fun linkPickerBack() = linkPickerController.back()

    fun linkPickerCancel() = linkPickerController.cancel()

    suspend fun linkPickerSelectSearchResult(item: LinkSearchItem): LinkPickerSearchOutcome =
        linkPickerController.selectSearchResult(item)

}
