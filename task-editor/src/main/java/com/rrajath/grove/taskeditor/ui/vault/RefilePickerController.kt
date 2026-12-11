package com.rrajath.grove.taskeditor.ui.vault

import com.rrajath.grove.coremodel.AppDispatchers
import com.rrajath.grove.coremodel.ui.util.UiText
import com.rrajath.grove.coreorg.org.ArchiveLocation
import com.rrajath.grove.coreorg.org.ArchiveTarget
import com.rrajath.grove.coreorg.org.OrgHeadline
import com.rrajath.grove.coreorg.vault.Vault
import com.rrajath.grove.orgeditorui.ui.editor.LinkSearchItem
import com.rrajath.grove.orgeditorui.ui.vault.RefileNotebook
import com.rrajath.grove.orgeditorui.ui.vault.RefileUiState
import com.rrajath.grove.orgeditorui.ui.vault.refileExcludedRanges
import com.rrajath.grove.orgeditorui.ui.vault.withSearchHit
import com.rrajath.grove.orgeditorui.ui.vault.headlineAtLine
import com.rrajath.grove.taskeditor.R
import com.rrajath.grove.taskeditor.port.TaskEditorAppPort
import com.rrajath.grove.taskeditor.port.TaskEditorIndex
import com.rrajath.grove.taskeditor.port.TaskEditorSettings
import com.rrajath.grove.taskeditor.vault.AutoArchive
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The refile sheet's browse/search state machine: notebook list, live search,
 * drill-down and the one-tap archive/last-used targets. Split out of
 * [DocumentViewModel], which keeps the actual move execution (it needs the
 * serialized edit path and undo snapshot) and only reads the picker's state.
 */
internal class RefilePickerController(
    private val scope: CoroutineScope,
    private val vaultFlow: StateFlow<Vault?>,
    private val index: TaskEditorIndex,
    private val settings: TaskEditorSettings,
    private val dispatchers: AppDispatchers,
    private val app: TaskEditorAppPort,
    private val loaded: () -> DocumentUiState.Loaded?,
    private val showToast: (UiText) -> Unit,
) {

    private val _refile = MutableStateFlow<RefileUiState?>(null)
    val state: StateFlow<RefileUiState?> = _refile

    /** The open picker, or null when the sheet is closed. */
    fun current(): RefileUiState? = _refile.value

    /** Dismiss the sheet (confirm/one-tap paths close it before executing). */
    fun close() {
        _refile.value = null
    }

    /**
     * Open the sheet for [sources]. Refile several headlines at once; one inside
     * another selected headline's subtree travels with it rather than being
     * moved on its own.
     */
    fun start(sources: List<OrgHeadline>) {
        val headline = sources.firstOrNull() ?: return
        _refile.value = RefileUiState(sourceLine = headline.lineIndex, sourceLines = sources.map { it.lineIndex })
        scope.launch {
            // Read file names + note counts from the Room index, not vault.notebooks()
            // (which re-reads and re-parses every .org file just to count level-1
            // headlines). Both columns are already on NotebookEntity.
            val notebooks = index.notebooks()
                .sortedBy { it.fileName }
                .map { RefileNotebook(it.fileName, it.noteCount) }
                .toImmutableList()
            val settings = settings.settings.first()
            // Offered for several headlines only when they all archive to the same place.
            val archiveTarget = loaded()?.let { loaded ->
                val targets = sources.map {
                    ArchiveLocation.resolve(loaded.document, it, AutoArchive.settingsFallback(settings), loaded.fileName)
                }
                targets.distinct().singleOrNull()
            }
            val lastUsedTarget = settings.lastRefileFile?.let { fileName ->
                ArchiveTarget(fileName, settings.lastRefileHeadingPath.split('/').filter { it.isNotEmpty() })
            }
            _refile.value = _refile.value?.copy(
                notebooks = notebooks, archiveTarget = archiveTarget, lastUsedTarget = lastUsedTarget,
            )
        }
        // Separate so the notebook list never waits on the vault-wide heading query.
        scope.launch {
            val searchIndex = index.refileSearchIndex()
            _refile.value = _refile.value?.copy(searchIndex = searchIndex)
        }
    }

    /**
     * A tap on a refile live-search result: leaves the picker exactly where
     * picking that file or heading in the drill-down would (see
     * [withSearchHit]), ready for the usual confirm. False (with a toast) when
     * the file can't be opened or the hit is stale or inside the moved subtree.
     */
    suspend fun selectSearchResult(item: LinkSearchItem): Boolean {
        if (_refile.value == null) return false
        val loaded = loaded() ?: return false
        val sameFile = item.fileName == loaded.fileName
        val doc = if (sameFile) {
            loaded.document
        } else {
            withContext(dispatchers.io) { vaultFlow.value?.open(item.fileName) }
        }
        if (doc == null) {
            showToast(UiText.res(R.string.location_open_failed, item.fileName.removeSuffix(".org")))
            return false
        }
        // Re-read after the open: the sheet may have been dismissed, or its
        // notebook list / index may have landed, while the file was loading.
        val picker = _refile.value ?: return false
        val excluded = if (sameFile) refileExcludedRanges(doc, picker.sourceLines) else emptyList()
        val next = picker.withSearchHit(item, doc, excluded)
        if (next == null) {
            showToast(UiText.raw(app.string(R.string.refile_search_stale_heading)))
            return false
        }
        _refile.value = next
        return true
    }

    fun pickNotebook(fileName: String) {
        val loaded = loaded() ?: return
        scope.launch {
            val doc = if (fileName == loaded.fileName) {
                loaded.document
            } else {
                withContext(dispatchers.io) { vaultFlow.value?.open(fileName) }
            }
            if (doc == null) {
                showToast(UiText.res(R.string.location_open_failed, fileName.removeSuffix(".org")))
                return@launch
            }
            _refile.value = _refile.value?.copy(pickedFile = fileName, pickedDoc = doc, path = persistentListOf())
        }
    }

    fun drillInto(line: Int) {
        _refile.value = _refile.value?.let { it.copy(path = (it.path + line).toImmutableList()) }
    }

    /** Pop one drill-down level, or return to the notebook list from a file's top level. */
    fun back() {
        _refile.value = _refile.value?.let {
            if (it.path.isNotEmpty()) it.copy(path = it.path.dropLast(1).toImmutableList())
            else it.copy(pickedFile = null, pickedDoc = null)
        }
    }

    fun cancel() {
        _refile.value = null
    }
}
