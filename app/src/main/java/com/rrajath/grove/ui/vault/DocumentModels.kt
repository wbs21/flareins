package com.rrajath.grove.ui.vault

import androidx.compose.runtime.Immutable
import com.rrajath.grove.org.AdvancedPlanning
import com.rrajath.grove.org.ArchiveTarget
import com.rrajath.grove.org.OrgDocument
import com.rrajath.grove.org.OrgMutations
import com.rrajath.grove.ui.editor.LinkSearchItem
import com.rrajath.grove.ui.util.UiText
import com.rrajath.grove.vault.Vault
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf

sealed class DocumentUiState {
    data object Loading : DocumentUiState()
    data class Loaded(
        val fileName: String,
        val document: OrgDocument,
        /**
         * Set by an outline edit that knows where every heading went: carries a
         * heading line of the previous document to its line in [document] (null
         * once deleted), so the outline's collapsed set follows the headings.
         */
        val lineRemap: ((Int) -> Int?)? = null,
    ) : DocumentUiState()
    data class Error(val message: UiText) : DocumentUiState()
}

/** Transient bottom-center pill message (design spec: ~1.9s). */
data class OutlineToast(val message: UiText, val id: Long)

/**
 * Undoable-operation snackbar (design spec: ~4.2s with an UNDO action). A
 * notice with nothing to undo sets [undoable] false, so the bar shows no UNDO
 * and a tap can't revert an earlier action.
 */
data class OutlineSnack(val message: UiText, val id: Long, val undoable: Boolean = true)

/**
 * One-shot signal that marking the heading at [lineIndex] done advanced its
 * repeating SCHEDULED and/or DEADLINE ([planning] says which), so Read mode can
 * flash the moved date chips. [id] makes each mark-done a distinct event.
 */
data class RepeatAdvance(val lineIndex: Int, val planning: AdvancedPlanning, val id: Long)

/** Outcome of resolving a tapped org link; see [DocumentViewModel.openOrgLink]. */
sealed interface LinkResolution {
    /** Open Read mode of a heading (in this file or another). */
    data class Note(val ref: NoteRef) : LinkResolution
    /** Open a whole file's outline. */
    data class Outline(val fileName: String) : LinkResolution
    /** Hand a URI to the OS (`http`, `mailto`, `tel`, …). */
    data class External(val uri: String) : LinkResolution
    /** Nothing matched; [label] is shown to the user. */
    data class NotFound(val label: String) : LinkResolution
}

/** One step of refile-picker drill-down state (design spec Gestures screen). */
@Immutable
data class RefileNotebook(val fileName: String, val noteCount: Int)

data class RefileUiState(
    /** Line index of the headline being refiled (in the current document). */
    val sourceLine: Int,
    /**
     * Every headline being refiled, in document order: just [sourceLine], or a
     * bulk selection's top-level headlines (see [OrgMutations.selectedRoots]).
     */
    val sourceLines: List<Int> = listOf(sourceLine),
    /** Null while the notebook list is loading. */
    val notebooks: ImmutableList<RefileNotebook>? = null,
    val pickedFile: String? = null,
    val pickedDoc: OrgDocument? = null,
    /** Drill-down trail of headline lineIndexes inside [pickedDoc]; empty = top level. */
    val path: ImmutableList<Int> = persistentListOf(),
    /** Effective `ARCHIVE` target for the source headline (nearest-ancestor-wins), if any. */
    val archiveTarget: ArchiveTarget? = null,
    /** Destination of the most recent successful refile, if any. */
    val lastUsedTarget: ArchiveTarget? = null,
    /** Vault-wide file + heading index for the sheet's live search; null while loading (see [loadRefileSearchIndex]). */
    val searchIndex: ImmutableList<LinkSearchItem>? = null,
)

/**
 * A note editor's unsaved buffer, handed to [DocumentViewModel] while read mode is
 * showing the very note the editor holds. Read mode then renders what was typed
 * rather than what is on disk, which is what makes the Read/Edit toggle free of
 * any write of its own (Settings § Notes → Auto-save notes).
 *
 * @param lineIndex the edited headline's line in the on-disk file.
 * @param text the editor's current subtree text for that headline.
 * @param wholeFile [text] is the whole file (Dailies' whole-file editor), not one
 *   subtree; [lineIndex] is then ignored and read mode renders [text] outright.
 */
data class PendingEdit(val fileName: String, val lineIndex: Int, val text: String, val wholeFile: Boolean = false)
