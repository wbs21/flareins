package com.rrajath.grove.taskeditor.ui.editor

import com.rrajath.grove.coreorg.org.OrgKeywords
import com.rrajath.grove.coremodel.ui.util.UiText
import java.time.LocalDateTime
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf

enum class EditRegion { INTRO, PREFACE, FILE_PROPERTIES, HEADING_PROPERTIES, HEADING_LOGBOOK, BLOCK, WHOLE_FILE }

data class EditorUiState(
    val loading: Boolean = true,
    val fileName: String = "",
    val lineIndex: Int = 0,
    /** Non-null when this session edits a scoped region (see [EditorViewModel.loadRegion])
     *  rather than a headline's subtree. [lineIndex] anchors the headline for the
     *  HEADING_* regions and is meaningless for INTRO / PREFACE / FILE_PROPERTIES. */
    val region: EditRegion? = null,
    /** The line range the region was loaded from, markers included; the save path
     *  recomputes it from the fresh file and falls back to this. */
    val regionRange: IntRange? = null,
    /**
     * Subtree editor only: the file lines the buffer occupies on disk, as of
     * [loadedRevision]. Set to the subtree at load and to exactly the lines each
     * save wrote, so the next save replaces those lines and nothing else. The
     * subtree can't be re-derived from the file after a save: a top-level heading
     * typed into the buffer becomes a sibling on disk and would survive being
     * deleted from the buffer. Null (or a stale revision) falls back to the
     * subtree at [lineIndex].
     */
    val ownedSpan: IntRange? = null,
    /**
     * The file's text at [ownedSpan] as of [loadedRevision]. Delete finds the
     * subtree by these lines when the file changed since (another writer moved
     * them), and refuses rather than guess when they're gone or ambiguous.
     */
    val ownedLines: List<String>? = null,
    /** The note's subtree text being edited (or the scoped region's raw text, when [region] is set). */
    val buffer: String = "",
    /** Explicit initial cursor offset into [buffer], set only by [EditorViewModel.loadNewWholeFile]'s
     *  `%?`-placeholder seed; every other load path leaves this null and the field falls back to
     *  end-of-buffer on first load. */
    val cursor: Int? = null,
    val loadedRevision: String? = null,
    val keywords: OrgKeywords = OrgKeywords.DEFAULT,
    val dirty: Boolean = false,
    val error: UiText? = null,
    /** File changed on disk since load; offer overwrite (Force Save). */
    val staleFile: Boolean = false,
    /**
     * Incremented on every [EditorViewModel.load] / [EditorViewModel.loadRegion]
     * completion so the editor re-seeds its text field on Reload even when a fast
     * disk read finishes within one frame and `StateFlow` conflates the
     * `loading: false -> true -> false` edge.
     */
    val loadRevision: Long = 0,
    val allTags: ImmutableList<String> = persistentListOf(),
    /**
     * Counts buffer rewrites that did *not* come from the text field: today
     * only the metadata sheet's mutations. The editor screen pushes the buffer
     * into the field when this changes, and never otherwise: inferring
     * "external rewrite" from the buffer text alone made fast typing race the
     * one-frame lag of the field→view-model report, and re-pushing the older
     * buffer swallowed the characters typed in between. Reset to 0 by [load].
     */
    val bufferRevision: Long = 0,
    /** When the buffer was last written to disk (auto-save or explicit Save), for the
     *  top bar's save icon. Tracked here (not per-screen `remember`) so both
     *  [EditorViewModel]'s own idle auto-save and an explicit save update it the same way. */
    val lastSavedAt: LocalDateTime? = null,
) {
    /**
     * 0-based file line of [buffer]'s first line, for the editor's line-number gutter:
     * 0 for the whole file, the region's first line for a scoped region, and the
     * subtree's owned span (falling back to its headline) otherwise.
     */
    val bufferFirstFileLine: Int
        get() = when (region) {
            EditRegion.WHOLE_FILE -> 0
            null -> ownedSpan?.first ?: lineIndex
            else -> regionRange?.takeUnless { it.isEmpty() }?.first ?: 0
        }
}
