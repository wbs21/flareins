package com.rrajath.grove.ui.vault

import android.provider.DocumentsContract
import androidx.compose.runtime.Immutable
import androidx.core.net.toUri
import com.rrajath.grove.coremodel.settings.PinnedItem
import com.rrajath.grove.coremodel.sync.SyncState
import com.rrajath.grove.coremodel.ui.util.UiText
import com.rrajath.grove.coreorg.vault.Vault
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.ImmutableMap
import kotlinx.collections.immutable.ImmutableSet
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.collections.immutable.persistentSetOf
import kotlinx.coroutines.flow.first

/**
 * The vault folder's own name, from its SAF tree URI — e.g. a URI whose tree
 * document id is `primary:Documents/org` yields `org`. Used as the breadcrumb
 * root in the drill-down view; falls back to "" when there's no vault
 * or the id can't be read. Empty means "no name": the screen shows the
 * translated "Notebooks" instead.
 */
internal fun vaultDisplayName(treeUri: String?): String {
    if (treeUri.isNullOrEmpty()) return ""
    return runCatching {
        DocumentsContract.getTreeDocumentId(treeUri.toUri())
            .substringAfterLast('/')
            .substringAfterLast(':')
    }.getOrDefault("")
}

data class NotebookItem(
    /** Vault-relative path with `/` separators, e.g. `projects/clients/acme.org`. */
    val fileName: String,
    val noteCount: Int,
    val lastModified: Long,
    val hasConflict: Boolean,
    /** User-chosen monogram palette key; null = derive one from the file name. */
    val color: String? = null,
    /** Position in the pinned list (0 = topmost). -1 means not pinned. */
    val pinnedIndex: Int = -1,
    /** Label to show in the notebooks list: the base file name or the cached `#+TITLE:`. */
    val displayName: String = fileName,
    /** False while this is a discovery stub whose content hasn't been parsed yet. */
    val isIndexed: Boolean = true,
) {
    val isPinned: Boolean get() = pinnedIndex >= 0

    /** Parent directory of [fileName], or `""` for a root-level file. */
    val dir: String get() = fileName.substringBeforeLast('/', "")
}

/** One row of the unified Pinned strip, in chronological pin order. */
sealed interface PinnedRow {
    data class File(val item: NotebookItem) : PinnedRow
    data class Folder(val node: FolderNode) : PinnedRow
}

sealed class NotebooksUiState {
    /**
     * A folder is set but its vault hasn't opened yet (settings and the file
     * store load after the first frame of a cold start). Renders nothing: showing
     * [NoVault] there flashed the choose-folder screen on every cold start.
     */
    data object Loading : NotebooksUiState()

    data object NoVault : NotebooksUiState()

    @Immutable
    data class Loaded(
        /** Every notebook, flat and sorted — for the top-bar sync icon and the row dialogs. */
        val notebooks: ImmutableList<NotebookItem>,
        /** Pinned notebooks, pin order; kept for the row dialogs / callers that only want files. */
        val pinned: ImmutableList<NotebookItem> = persistentListOf(),
        /**
         * The Pinned strip: pinned files and folders interleaved in the single
         * chronological pin order. Rendered as one block above the tree.
         */
        val pinnedStrip: ImmutableList<PinnedRow> = persistentListOf(),
        /**
         * The pins that resolve to something on screen, in strip order: what Move
         * up/down steps through, so a stale pin never swallows a move.
         */
        val livePins: ImmutableList<PinnedItem> = persistentListOf(),
        /** The inline tree (variant 1a), flattened to display rows for the current expansion. */
        val rows: ImmutableList<NotebookTreeRow> = persistentListOf(),
        /** Pinned folders, pin order; a pinned folder is shown ONLY in the strip, not in [rows]. */
        val pinnedFolders: ImmutableList<FolderNode> = persistentListOf(),
        /**
         * For each currently-expanded pinned folder, the display rows of its
         * subtree (depths shifted to indent under its flush strip row). Lets a
         * pinned folder expand in place in the strip; empty for collapsed ones.
         */
        val pinnedFolderExpansions: ImmutableMap<String, ImmutableList<NotebookTreeRow>> = persistentMapOf(),
        /** Directory paths currently expanded — lets the pinned strip's folder rows share the tree's caret state. */
        val expandedFolders: ImmutableSet<String> = persistentSetOf(),
        /** Per-folder icon-colour overrides, so the drill-down view tints its folder tiles like the tree. */
        val folderColors: ImmutableMap<String, String> = persistentMapOf(),
        /** True when the tree contains at least one folder (gates the expand/collapse-all button). */
        val hasFolders: Boolean = false,
        /** True when no folder is expanded (picks the expand-all vs collapse-all icon). */
        val allFoldersCollapsed: Boolean = true,
        /** The vault folder's own display name — the breadcrumb root in the drill-down view (1b); "" = unknown. */
        val vaultDisplayName: String = "",
        val syncState: SyncState = SyncState.Idle,
        val lastSyncAt: Long? = null,
        /** Reminders waiting on POST_NOTIFICATIONS/exact-alarm access (permission banner). */
        val remindersPendingPermission: Int = 0,
        /** Settings § Notebooks toggle: draw the per-file icon tile on each row. */
        val showFileIcons: Boolean = true,
        /** Settings § Notebooks toggle: render [flatRows]/[flatPinned] instead of the tree. */
        val flat: Boolean = false,
        /** Flat mode only: every file as a path-grouped row (pinned content excluded). */
        val flatRows: ImmutableList<NotebookItem> = persistentListOf(),
        /** Flat mode only: the Pinned strip as file rows (pinned files + pinned folders' files inline). */
        val flatPinned: ImmutableList<NotebookItem> = persistentListOf(),
        /** Settings § Notebooks sort order — for the drill-down view, which re-sorts one folder's rows. */
        val sort: NotebookSort = NotebookSort.DEFAULT,
        /**
         * Recursive `.org` count above which a folder row drills instead of
         * expanding. Always [FOLDER_DRILL_THRESHOLD] in release; debug builds can
         * lower it from Settings › Developer tools (see [folderDrillThresholdOverride]).
         */
        val drillThreshold: Int = FOLDER_DRILL_THRESHOLD,
        /**
         * Notebooks deleted here whose conflict copy (changed on another device)
         * is still on disk, sorted. They have no row, so the screen shows a banner
         * per name and counts them in the top-bar sync icon.
         */
        val orphanedConflicts: ImmutableList<String> = persistentListOf(),
    ) : NotebooksUiState()
}

/**
 * One-shot outcome of a notebook/folder create-or-rename, surfaced to
 * `NotebooksScreen` so it can dismiss the name dialog on success, or toast and
 * keep the dialog mounted (with the user's typed text) when the name collides.
 */
sealed interface NotebookEditEvent {
    /** The create/rename went through; the screen dismisses the open name dialog. */
    data object Succeeded : NotebookEditEvent
    /** [message] names the collision; the screen toasts it and leaves the dialog open. */
    data class NameTaken(val message: UiText) : NotebookEditEvent
    /** A one-off outcome to toast (attachment moves and deletes). */
    data class Message(val message: UiText) : NotebookEditEvent
}
