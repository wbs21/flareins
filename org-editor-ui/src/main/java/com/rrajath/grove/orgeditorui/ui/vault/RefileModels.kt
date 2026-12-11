package com.rrajath.grove.orgeditorui.ui.vault

import com.rrajath.grove.coreorg.org.ArchiveTarget
import com.rrajath.grove.coreorg.org.OrgDocument
import com.rrajath.grove.orgeditorui.ui.editor.LinkSearchItem
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf

/** State of the two-step refile destination picker (see `ui/screens/RefileSheet.kt`). */
data class RefileUiState(
    /** Line index of the headline being refiled (in the current document). */
    val sourceLine: Int,
    /**
     * Every headline being refiled, in document order: just [sourceLine], or a
     * bulk selection's top-level headlines (see `OrgMutations.selectedRoots`).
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
    /** Vault-wide file + heading index for the sheet's live search; null while loading (loaded from the outline snapshot by the caller). */
    val searchIndex: ImmutableList<LinkSearchItem>? = null,
)
