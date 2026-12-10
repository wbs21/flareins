package com.rrajath.grove.taskeditor.ui.vault

import androidx.compose.runtime.Immutable
import com.rrajath.grove.coreorg.org.AdvancedPlanning
import com.rrajath.grove.coreorg.org.OrgDocument
import com.rrajath.grove.coremodel.ui.util.UiText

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
