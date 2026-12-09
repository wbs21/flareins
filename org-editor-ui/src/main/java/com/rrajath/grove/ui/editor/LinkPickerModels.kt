package com.rrajath.grove.orgeditorui.ui.editor

import com.rrajath.grove.coreorg.org.OrgDocument
import com.rrajath.grove.orgeditorui.ui.vault.RefileNotebook
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf

/**
 * State for the toolbar's "insert a link" bottom sheet: a notebook drill-down
 * (browse mode) plus a vault-wide live search over [searchIndex].
 */
data class LinkPickerUiState(
    /** Null while the notebook list / search index is still loading. */
    val notebooks: ImmutableList<RefileNotebook>? = null,
    val pickedFile: String? = null,
    val pickedDoc: OrgDocument? = null,
    /** Drill-down trail of headline lineIndexes inside [pickedDoc]; empty = top level. */
    val path: ImmutableList<Int> = persistentListOf(),
    val query: String = "",
    /** Vault-wide flat index for [query] to filter; null while still loading. */
    val searchIndex: ImmutableList<LinkSearchItem>? = null,
)
