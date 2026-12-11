package com.rrajath.grove.taskeditor.ui.editor

import com.rrajath.grove.coremodel.AppDispatchers
import com.rrajath.grove.coremodel.ui.util.UiText
import com.rrajath.grove.coreorg.vault.Vault
import com.rrajath.grove.orgeditorui.ui.editor.LinkFileHit
import com.rrajath.grove.orgeditorui.ui.editor.LinkHeadingHit
import com.rrajath.grove.orgeditorui.ui.editor.LinkPickerSearchOutcome
import com.rrajath.grove.orgeditorui.ui.editor.LinkPickerUiState
import com.rrajath.grove.orgeditorui.ui.editor.LinkSearchItem
import com.rrajath.grove.orgeditorui.ui.editor.linkSearchIndex
import com.rrajath.grove.orgeditorui.ui.vault.RefileNotebook
import com.rrajath.grove.orgeditorui.ui.vault.headlineAtLine
import com.rrajath.grove.taskeditor.R
import com.rrajath.grove.taskeditor.port.TaskEditorIndex
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Link picker (toolbar link flyout: "File or heading"): a drill-down over the
 * vault (browse mode) plus a vault-wide live search, together with the
 * property-key suggestion counts that the editor's property flyout shares.
 *
 * Always starts at the notebook list, never the file being edited: unlike
 * refile/archive there is no "natural" source location to pre-pick here. At a
 * file's top level the picker links to the whole file; drilled into a heading
 * it links to that heading. EditNoteScreen decides between an id link and a
 * plain one once a target is committed.
 *
 * State lives here rather than in [EditorViewModel], which only forwards calls
 * and re-exposes the flows so its public surface stays unchanged.
 */
internal class LinkPickerController(
    private val scope: CoroutineScope,
    private val vaultFlow: StateFlow<Vault?>,
    private val index: TaskEditorIndex,
    private val dispatchers: AppDispatchers,
    /** Surfaces an error as the editor snackbar (`undoable = false` at each site). */
    private val notify: (UiText, Boolean) -> Unit,
) {

    private val _state = MutableStateFlow<LinkPickerUiState?>(null)
    val state: StateFlow<LinkPickerUiState?> = _state

    // Property-key suggestions: how often the vault uses each drawer key, loaded
    // when a property key is first typed (rememberPropertyKeySuggestions), not on
    // open. Cached vault-wide in HeadingOutlineCache, so a reload is a map lookup
    // unless the index changed. Not settings-gated.
    private val _propertyKeyCounts = MutableStateFlow<Map<String, Int>>(emptyMap())
    val propertyKeyCounts: StateFlow<Map<String, Int>> = _propertyKeyCounts
    private var propertyKeyCountsJob: Job? = null

    fun loadPropertyKeyCounts() {
        if (propertyKeyCountsJob?.isActive == true) return
        propertyKeyCountsJob = scope.launch {
            _propertyKeyCounts.value = index.propertyKeyCounts()
        }
    }

    fun start() {
        _state.value = LinkPickerUiState()
        scope.launch {
            // File names + counts + heading titles come from the Room index; opening
            // and re-parsing every .org file just to list/search them would be
            // O(files) work on every picker open instead of two indexed queries.
            // Cached across opens until the index changes (HeadingOutlineCache).
            val sortedNotebooks = index.notebooks().sortedBy { it.fileName }
                .map { RefileNotebook(it.fileName, it.noteCount) }
                .toImmutableList()
            val searchIndex = index.linkPickerSearchIndex()
            _state.update { it?.copy(notebooks = sortedNotebooks, searchIndex = searchIndex) }
        }
    }

    fun queryChange(query: String) {
        _state.update { it?.copy(query = query) }
    }

    fun pickNotebook(fileName: String) {
        scope.launch {
            val doc = vaultFlow.value?.open(fileName) ?: run {
                notify(UiText.res(R.string.location_open_failed, fileName.removeSuffix(".org")), false)
                return@launch
            }
            _state.update {
                it?.copy(pickedFile = fileName, pickedDoc = doc, path = persistentListOf(), query = "")
            }
        }
    }

    fun drillInto(line: Int) {
        _state.update { it?.copy(path = (it.path + line).toImmutableList()) }
    }

    /** Pop one drill level, or return to the notebook list from a file's top level. */
    fun back() {
        _state.update { r ->
            r ?: return@update r
            if (r.path.isNotEmpty()) r.copy(path = r.path.dropLast(1).toImmutableList())
            else r.copy(pickedFile = null, pickedDoc = null)
        }
    }

    fun cancel() {
        _state.value = null
    }

    /**
     * A tap on a live-search result. A file drills into it, same as picking it
     * from the notebook list; a heading with sub-headings drills into it too
     * (jumping straight past whatever level the search skipped); a leaf heading
     * (no sub-headings) comes back ready to confirm right away instead of
     * drilling into an empty "no sub-headings" screen.
     */
    suspend fun selectSearchResult(item: LinkSearchItem): LinkPickerSearchOutcome {
        val vault = vaultFlow.value ?: return LinkPickerSearchOutcome.Failed
        val cur = _state.value
        val doc = cur?.takeIf { it.pickedFile == item.fileName }?.pickedDoc
            ?: withContext(dispatchers.io) { vault.open(item.fileName) }
        if (doc == null) {
            notify(UiText.res(R.string.location_open_failed, item.fileName.removeSuffix(".org")), false)
            return LinkPickerSearchOutcome.Failed
        }
        return when (item) {
            is LinkFileHit -> {
                _state.update {
                    it?.copy(pickedFile = item.fileName, pickedDoc = doc, path = persistentListOf(), query = "")
                }
                LinkPickerSearchOutcome.Drilled
            }
            is LinkHeadingHit -> {
                val heading = doc.headlineAtLine(item.lineIndex) ?: run {
                    notify(UiText.res(R.string.editor_link_heading_gone), false)
                    return LinkPickerSearchOutcome.Failed
                }
                if (doc.hasDescendants(heading)) {
                    val ancestry = generateSequence(heading, doc::parent).toList().asReversed()
                        .map { it.lineIndex }
                        .toImmutableList()
                    _state.update {
                        it?.copy(pickedFile = item.fileName, pickedDoc = doc, path = ancestry, query = "")
                    }
                    LinkPickerSearchOutcome.Drilled
                } else {
                    _state.update { it?.copy(pickedFile = item.fileName, pickedDoc = doc, query = "") }
                    LinkPickerSearchOutcome.ReadyToConfirm(doc, item.fileName, heading)
                }
            }
        }
    }
}
