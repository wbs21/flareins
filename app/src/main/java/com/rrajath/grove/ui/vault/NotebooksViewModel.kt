package com.rrajath.grove.ui.vault

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.rrajath.grove.AppDispatchers
import com.rrajath.grove.R
import com.rrajath.grove.attach.AttachConfig
import com.rrajath.grove.attach.AttachmentInventory
import com.rrajath.grove.attach.AttachmentLifecycle
import com.rrajath.grove.attach.attachDirLabel
import com.rrajath.grove.attach.notebookMoveMessage
import com.rrajath.grove.data.FavoritesRepository
import com.rrajath.grove.data.GroveDatabase
import com.rrajath.grove.settings.NotebookDisplayNameMode
import com.rrajath.grove.settings.PinKind
import com.rrajath.grove.settings.PinnedItem
import com.rrajath.grove.settings.SettingsRepository
import com.rrajath.grove.sync.SyncTrigger
import com.rrajath.grove.ui.factory
import com.rrajath.grove.ui.util.UiText
import com.rrajath.grove.vault.Vault
import com.rrajath.grove.vault.vaultPath
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.collections.immutable.toImmutableMap
import kotlinx.collections.immutable.toImmutableSet
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class NotebooksViewModel(
    private val vaultFlow: StateFlow<Vault?>,
    private val database: GroveDatabase,
    private val settingsRepository: SettingsRepository,
    private val sync: SyncTrigger,
    private val dispatchers: AppDispatchers,
    /** Attach-dir lifecycle; null skips attach-dir bookkeeping. */
    private val attachments: () -> AttachmentLifecycle? = { null },
    /** Favorites to re-key when a notebook or folder is renamed/moved; null skips that bookkeeping. */
    private val favoritesRepository: FavoritesRepository? = null,
) : ViewModel() {

    // One-shot create/rename outcomes for the name dialogs (see NotebookEditEvent).
    private val _editEvents = MutableSharedFlow<NotebookEditEvent>(extraBufferCapacity = 1)
    val editEvents: SharedFlow<NotebookEditEvent> = _editEvents

    // Folder expansion, in-memory source of truth (PERFORMANCE_AUDIT_2026-09-16
    // D1): a folder row used to wait on a DataStore write (read-modify-write +
    // fsync) landing and the settings flow re-emitting before it could move.
    // Seeded once from the persisted value in init; the DataStore write below
    // is write-behind and debounced, so it never gates the tap-to-move.
    private val expandedFoldersFlow = MutableStateFlow<Set<String>?>(null)
    private val expandedFoldersToPersist =
        MutableSharedFlow<Set<String>>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /** What the tree is built from: no folder chosen, a folder whose vault is still opening, or [TreeInputs]. */
    private sealed interface TreeSource {
        data object NoVault : TreeSource
        data object Opening : TreeSource
    }

    private data class TreeInputs(
        val items: List<NotebookItem>,
        val showFileIcons: Boolean,
        /** Settings § Notebooks: render one flat file list instead of the folder tree. */
        val flattenFolders: Boolean,
        val expandedFolders: Set<String>,
        val vaultDisplayName: String,
        val folderColors: Map<String, String>,
        val pinnedFolders: List<String>,
        /** The single ordered pin list (files + folders) that drives the strip. */
        val pinnedItems: List<PinnedItem>,
        /** Settings § Notebooks sort order; never reorders pinned notebooks/folders. */
        val sort: NotebookSort,
    ) : TreeSource

    // Built separately from the sync banner inputs: syncManager.state ticks once
    // per pulled file during a sync, and must not re-map/re-group the whole tree.
    private val treeInputs = combine(
        vaultFlow,
        database.indexDao().notebooksFlow(),
        settingsRepository.settings,
        expandedFoldersFlow.filterNotNull(),
    ) { vault, notebooks, settings, expandedFolders ->
        if (vault == null) {
            return@combine if (settings.vaultTreeUri != null) TreeSource.Opening else TreeSource.NoVault
        }
        val items = notebooks.map {
            NotebookItem(
                fileName = it.fileName,
                noteCount = it.noteCount,
                lastModified = it.lastModified,
                hasConflict = it.conflictFileName != null,
                color = settings.notebookColors[it.fileName],
                pinnedIndex = settings.pinnedNotebooks.indexOf(it.fileName),
                displayName = if (
                    settings.notebookDisplayNameMode == NotebookDisplayNameMode.TITLE &&
                    !it.title.isNullOrBlank()
                ) it.title else it.fileName.substringAfterLast('/'),
                isIndexed = it.isIndexed,
            )
        }
        val inputs: TreeSource = TreeInputs(
            items,
            settings.showNotebookFileIcons,
            settings.flattenNotebookFolders,
            expandedFolders,
            vaultDisplayName(settings.vaultTreeUri),
            settings.folderColors,
            settings.pinnedFolders,
            settings.pinnedItems,
            NotebookSort(settings.notebookSortKey, settings.notebookSortAscending),
        )
        inputs
    }.distinctUntilChanged()

    // The built tree, rebuilt only when the tree inputs actually change — and on
    // Dispatchers.Default, never the main thread. Keeping this out of the combine
    // below matters: syncManager.state ticks once per pulled file, so folding the
    // build into that combine re-grouped and re-sorted the whole vault once per
    // file of every sync (and did it on viewModelScope's Main.immediate).
    private val builtTree: Flow<NotebooksUiState> = treeInputs
        .map { inputs ->
            when (inputs) {
                TreeSource.NoVault -> NotebooksUiState.NoVault
                TreeSource.Opening -> NotebooksUiState.Loading
                is TreeInputs -> buildLoaded(inputs)
            }
        }
        .flowOn(dispatchers.default)

    val state: StateFlow<NotebooksUiState> = combine(
        builtTree,
        sync.state,
        sync.lastResult,
        database.reminderDao().pendingCountFlow(System.currentTimeMillis()),
        folderDrillThresholdOverride,
    ) { loaded, syncState, lastResult, remindersPending, drillThreshold ->
        // Per-tick work is one shallow copy: the lists inside are shared, not rebuilt.
        if (loaded !is NotebooksUiState.Loaded) return@combine loaded
        loaded.copy(
            syncState = syncState,
            lastSyncAt = lastResult?.completedAt,
            orphanedConflicts = lastResult?.orphanedConflicts?.keys?.sorted()?.toImmutableList()
                ?: persistentListOf(),
            remindersPendingPermission = remindersPending,
            drillThreshold = drillThreshold,
        )
        // WhileSubscribed, not Eagerly: this is the nav start destination, so its
        // NavBackStackEntry (and this ViewModel) outlives every screen the user
        // opens on top. Eagerly kept the whole tree pipeline — the deep
        // distinctUntilChanged over TreeInputs, buildLoaded — recomputing per
        // pulled file during background syncs the user never sees. The 5s stop
        // timeout still covers rotation and quick navigation.
        // Seeded Loading, not NoVault: the first frame renders before any of this emits.
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), NotebooksUiState.Loading)

    /**
     * Group, sort and flatten one [TreeInputs] snapshot into the screen's state.
     * The sync-derived fields ([NotebooksUiState.Loaded.syncState],
     * `lastSyncAt`, `remindersPendingPermission`) are left at their defaults and
     * filled in by the combine above.
     */
    private fun buildLoaded(inputs: TreeInputs): NotebooksUiState.Loaded {
        return if (inputs.flattenFolders) {
            // Flat mode: no tree, no drill-down, no strip folders — every file is a
            // path-subtitled row. A pinned folder contributes its files to the strip
            // inline (flatPinnedRows), so its subtree is pulled from flatRows.
            NotebooksUiState.Loaded(
                notebooks = inputs.items.sortedWith(
                    compareBy<NotebookItem> { if (it.isPinned) it.pinnedIndex else Int.MAX_VALUE }
                        .then(inputs.sort.fileComparator)
                ).toImmutableList(),
                pinned = inputs.items.filter { it.isPinned }.sortedBy { it.pinnedIndex }.toImmutableList(),
                flat = true,
                flatRows = flatNotebookRows(inputs.items, inputs.pinnedItems, inputs.sort),
                flatPinned = flatPinnedRows(inputs.items, inputs.pinnedItems, inputs.sort),
                livePins = inputs.pinnedItems.filter { pi ->
                    when (pi.kind) {
                        PinKind.FILE -> inputs.items.any { it.fileName == pi.path }
                        PinKind.FOLDER -> inputs.items.any { it.dir == pi.path || it.dir.startsWith("${pi.path}/") }
                    }
                }.toImmutableList(),
                folderColors = inputs.folderColors.toImmutableMap(),
                hasFolders = false,
                vaultDisplayName = inputs.vaultDisplayName,
                showFileIcons = inputs.showFileIcons,
                sort = inputs.sort,
            )
        } else {
            val flat = inputs.items.sortedWith(
                compareBy<NotebookItem> { if (it.isPinned) it.pinnedIndex else Int.MAX_VALUE }
                    .then(inputs.sort.fileComparator)
            ).toImmutableList()
            val pinned = inputs.items.filter { it.isPinned }.sortedBy { it.pinnedIndex }.toImmutableList()
            // Folder nodes for the strip come from the full item list (a folder can
            // hold nothing but pinned files and still deserves a strip row).
            val stripNodes = buildFolderNodes(inputs.items, inputs.folderColors, inputs.pinnedFolders)
            val pinnedFolderNodeList = pinnedFolderNodes(
                inputs.items, inputs.folderColors, inputs.pinnedFolders, prebuiltNodes = stripNodes,
            )
            val pinnedFileByPath = pinned.associateBy { it.fileName }
            val pinnedFolderByDir = pinnedFolderNodeList.associateBy { it.dir }
            // The single chronological strip: resolve each pin token to its live row.
            val pinnedStrip = inputs.pinnedItems.mapNotNull { pi ->
                when (pi.kind) {
                    PinKind.FILE -> pinnedFileByPath[pi.path]?.let { PinnedRow.File(it) }
                    PinKind.FOLDER -> pinnedFolderByDir[pi.path]?.let { PinnedRow.Folder(it) }
                }
            }.toImmutableList()
            val pinnedPaths = pinned.mapTo(mutableSetOf()) { it.fileName }
            val treeItems = inputs.items.filterNot { it.fileName in pinnedPaths }
            // Second (and last) node map: the tree and the strip's expand-in-place
            // subtrees are built over treeItems, whose recursive counts must not
            // include the pinned files pulled out above.
            val treeNodes = buildFolderNodes(treeItems, inputs.folderColors, inputs.pinnedFolders)
            val pinnedFolderDirs = inputs.pinnedFolders.toSet()
            fun underPinnedFolder(dir: String) =
                pinnedFolderDirs.any { p -> dir == p || dir.startsWith("$p/") }
            // A pinned folder's subtree is excluded from the tree (it lives only in
            // the strip), so gate the expand/collapse-all affordance on what's left.
            // treeNodes' keys are exactly allFolderDirs(treeItems), by construction.
            val folderDirs = treeNodes.keys.filterNot { underPinnedFolder(it) }
            // Expand-in-place for the strip: only an expanded pinned folder carries
            // its subtree rows (a large one drills to 1b instead and never expands).
            val pinnedFolderExpansions = pinnedFolderNodeList
                .filter { it.dir in inputs.expandedFolders }
                .associate { node ->
                    node.dir to pinnedFolderSubtreeRows(
                        treeItems, node.dir, inputs.expandedFolders,
                        inputs.folderColors, inputs.pinnedFolders, inputs.sort,
                        prebuiltNodes = treeNodes,
                    )
                }.toImmutableMap()
            NotebooksUiState.Loaded(
                notebooks = flat,
                pinned = pinned,
                pinnedStrip = pinnedStrip,
                livePins = pinnedStrip.map {
                    when (it) {
                        is PinnedRow.File -> PinnedItem(PinKind.FILE, it.item.fileName)
                        is PinnedRow.Folder -> PinnedItem(PinKind.FOLDER, it.node.dir)
                    }
                }.toImmutableList(),
                rows =buildNotebookTree(
                    treeItems, inputs.expandedFolders, inputs.folderColors, inputs.pinnedFolders, inputs.sort,
                    prebuiltNodes = treeNodes,
                ),
                pinnedFolders = pinnedFolderNodeList,
                pinnedFolderExpansions = pinnedFolderExpansions,
                expandedFolders = inputs.expandedFolders.toImmutableSet(),
                folderColors = inputs.folderColors.toImmutableMap(),
                hasFolders = folderDirs.isNotEmpty(),
                allFoldersCollapsed = folderDirs.none { it in inputs.expandedFolders },
                vaultDisplayName = inputs.vaultDisplayName,
                showFileIcons = inputs.showFileIcons,
                sort = inputs.sort,
            )
        }
    }

    init {
        // Seed the in-memory expansion state once from whatever's persisted;
        // treeInputs won't emit until this lands (see expandedFoldersFlow.filterNotNull()).
        viewModelScope.launch {
            expandedFoldersFlow.value = settingsRepository.settings.first().expandedFolders
        }
        // Write-behind: coalesce a burst of taps (or one expand/collapse-all)
        // into a single DataStore write, well after the UI has already moved.
        @OptIn(FlowPreview::class)
        viewModelScope.launch {
            expandedFoldersToPersist.debounce(300).collect { settingsRepository.setExpandedFolders(it) }
        }
        // First open of a vault: expand every folder that recursively contains a
        // SCHEDULED/DEADLINE note, collapse the rest, then never re-run (a vault
        // that starts fully collapsed reads as empty). Waits for the index to
        // hold something so a pre-first-sync launch doesn't stamp an empty set.
        viewModelScope.launch {
            if (settingsRepository.settings.first().notebooksTreeDefaultsApplied) return@launch
            database.indexDao().notebooksFlow().first { it.isNotEmpty() }
            val planned = database.indexDao().plannedNotes().first()
            val defaults = firstOpenExpandedDirs(planned.map { it.fileName })
            settingsRepository.applyNotebooksTreeDefaults(defaults)
            expandedFoldersFlow.value = defaults
        }
    }

    fun requestSync() = sync.requestSync("manual")

    /** Folder row tap: flip that folder's expansion state (persisted write-behind, see D1). */
    fun toggleFolder(dir: String) {
        val current = expandedFoldersFlow.value ?: return
        val updated = if (dir in current) current - dir else current + dir
        expandedFoldersFlow.value = updated
        expandedFoldersToPersist.tryEmit(updated)
    }

    /** Top-bar expand/collapse-all: [expand] every folder in the current tree, or none. */
    fun setAllFoldersExpanded(expand: Boolean) {
        val loaded = state.value as? NotebooksUiState.Loaded ?: return
        val dirs = if (expand) {
            val pinnedDirs = loaded.pinnedFolders.map { it.dir }
            allFolderDirs(loaded.notebooks.filterNot { it.isPinned })
                .filterNot { dir -> pinnedDirs.any { dir == it || dir.startsWith("$it/") } }
                .toSet()
        } else {
            emptySet()
        }
        expandedFoldersFlow.value = dirs
        expandedFoldersToPersist.tryEmit(dirs)
    }

    fun saveVaultUri(uri: String) {
        viewModelScope.launch {
            settingsRepository.setVaultTreeUri(uri)
            // Picking a folder from the empty-vault state also completes onboarding;
            // stamp the current build as seen in the same write so the What's New
            // modal doesn't fire on this first run (see setOnboardingDone).
            settingsRepository.setOnboardingDone(true, com.rrajath.grove.BuildConfig.VERSION_CODE)
        }
    }

    /**
     * Create an empty notebook. [dir] is a vault-relative directory ("" = root);
     * the drill-down view passes the folder currently being browsed. [name] may
     * itself carry `/` segments, which [Vault.createNotebook] appends under [dir],
     * creating any missing folders.
     */
    fun createNotebook(name: String, dir: String = "") {
        val vault = vaultFlow.value ?: return
        viewModelScope.launch {
            if (vault.withWriteLock { vault.createNotebook(name.trim(), dir.trim('/')) }) {
                _editEvents.emit(NotebookEditEvent.Succeeded)
                sync.requestSync("notebook created")
            } else {
                _editEvents.emit(
                    NotebookEditEvent.NameTaken(UiText.res(R.string.location_notebook_exists))
                )
            }
        }
    }

    /**
     * Move a notebook into [newDir] (a vault-relative directory, "" = root),
     * keeping its file name. Re-keys the monogram colour and pin position onto
     * the new path via [com.rrajath.grove.settings.SettingsRepository.moveNotebookStyle]
     * and drops the stale index row so the next sync re-discovers it in place.
     */
    fun moveNotebook(
        path: String,
        newDir: String,
        moveAttachments: Boolean = false,
        inventory: AttachmentInventory = AttachmentInventory.Empty,
    ) {
        val vault = vaultFlow.value ?: return
        viewModelScope.launch {
            val newPath = vault.withWriteLock { vault.moveNotebook(path, newDir.trim('/')) }
            if (newPath != null) {
                database.indexDao().removeNotebook(path)
                val lifecycle = attachments()
                if (lifecycle != null && !inventory.isEmpty) {
                    val leaf = path.substringAfterLast('/')
                    val message = if (moveAttachments) {
                        val result = withContext(dispatchers.io) {
                            lifecycle.moveNotebookAttachments(path, newPath, inventory)
                        }
                        notebookMoveMessage(leaf, newDir.trim('/'), result)
                    } else {
                        UiText.res(R.string.notebooks_moved_attachments_stayed, leaf, attachDirLabel(path, lifecycle.config))
                    }
                    _editEvents.emit(NotebookEditEvent.Message(message))
                }
                settingsRepository.moveNotebookStyle(path, newPath)
                favoritesRepository?.rebaseFile(path, newPath)
                sync.requestSync("notebook moved")
            }
        }
    }

    /**
     * The attach dirs [fileName] owns (design 10.1), for the 1l move and 1n
     * delete sheets. Empty when attachments are off or the file has none, in
     * which case the plain move/delete flow runs.
     */
    suspend fun notebookAttachments(fileName: String): AttachmentInventory {
        val lifecycle = attachments() ?: return AttachmentInventory.Empty
        val vault = vaultFlow.value ?: return AttachmentInventory.Empty
        return withContext(dispatchers.io) {
            val doc = vault.open(fileName) ?: return@withContext AttachmentInventory.Empty
            runCatching { lifecycle.inventoryForFile(fileName, doc) }.getOrDefault(AttachmentInventory.Empty)
        }
    }

    /** Whether any attach dir sits at or under [dir], for the folder-delete confirm text. */
    suspend fun folderHasAttachments(dir: String): Boolean {
        val lifecycle = attachments() ?: return false
        return withContext(dispatchers.io) {
            runCatching { lifecycle.folderHasAttachments(dir) }.getOrDefault(false)
        }
    }

    fun renameNotebook(oldName: String, newBaseName: String) {
        val vault = vaultFlow.value ?: return
        // Rename never moves between folders: re-prefix the original directory.
        val dirPrefix = oldName.substringBeforeLast('/', "").let { if (it.isEmpty()) "" else "$it/" }
        val newName = dirPrefix + newBaseName.trim()
        val target = newName.let { if (it.endsWith(".org")) it else "$it.org" }
        if (target == oldName) {
            // Confirmed without changing the name — nothing to do, just close.
            viewModelScope.launch { _editEvents.emit(NotebookEditEvent.Succeeded) }
            return
        }
        viewModelScope.launch {
            if (vault.withWriteLock { vault.renameNotebook(oldName, newName) }) {
                database.indexDao().removeNotebook(oldName)
                settingsRepository.moveNotebookStyle(oldName, target)
                favoritesRepository?.rebaseFile(oldName, target)
                _editEvents.emit(NotebookEditEvent.Succeeded)
            } else {
                _editEvents.emit(
                    NotebookEditEvent.NameTaken(UiText.res(R.string.location_notebook_exists))
                )
            }
            sync.requestSync("notebook renamed")
        }
    }

    fun deleteNotebook(
        name: String,
        deleteAttachments: Boolean = false,
        inventory: AttachmentInventory = AttachmentInventory.Empty,
    ) {
        val vault = vaultFlow.value ?: return
        viewModelScope.launch {
            if (vault.withWriteLock { vault.deleteNotebook(name) }) {
                database.indexDao().removeNotebook(name)
                val lifecycle = attachments()
                if (lifecycle != null && !inventory.isEmpty) {
                    val leaf = name.substringAfterLast('/')
                    val message = if (deleteAttachments) {
                        val result = withContext(dispatchers.io) {
                            lifecycle.deleteDirs(name, inventory) { id -> lifecycle.heldInDir(name, id) }
                        }
                        if (result.failed > 0) {
                            UiText.plural(R.plurals.notebooks_deleted_attachments_failed, result.failed, leaf, result.failed)
                        } else {
                            UiText.res(R.string.notebooks_deleted_with_attachments, leaf)
                        }
                    } else {
                        UiText.res(R.string.notebooks_deleted_attachments_kept, leaf, attachDirLabel(name, lifecycle.config))
                    }
                    _editEvents.emit(NotebookEditEvent.Message(message))
                }
            }
            sync.requestSync("notebook deleted")
        }
    }

    fun setNotebookColor(fileName: String, colorKey: String) {
        viewModelScope.launch { settingsRepository.setNotebookColor(fileName, colorKey) }
    }

    fun forceReload(name: String) {
        viewModelScope.launch { sync.forceReload(name) }
    }

    fun pinNotebook(fileName: String) {
        viewModelScope.launch { settingsRepository.pinNotebook(fileName) }
    }

    fun unpinNotebook(fileName: String) {
        viewModelScope.launch { settingsRepository.unpinNotebook(fileName) }
    }

    fun pinFolder(dir: String) {
        viewModelScope.launch { settingsRepository.pinFolder(dir) }
    }

    fun unpinFolder(dir: String) {
        viewModelScope.launch { settingsRepository.unpinFolder(dir) }
    }

    /** Swap [item] with its visible neighbour [delta] slots away in the Pinned strip (-1 up, +1 down). */
    fun movePin(item: PinnedItem, delta: Int) {
        val pins = (state.value as? NotebooksUiState.Loaded)?.livePins ?: return
        val from = pins.indexOf(item)
        val neighbor = if (from < 0) null else pins.getOrNull(from + delta)
        if (neighbor != null) viewModelScope.launch { settingsRepository.swapPinnedItems(item, neighbor) }
    }

    fun setFolderColor(dir: String, colorKey: String) {
        viewModelScope.launch { settingsRepository.setFolderColor(dir, colorKey) }
    }

    /**
     * Rename [dir] in place (keeping its parent). Moves every descendant `.org`
     * file, drops their stale index rows, re-keys the folder's (and every
     * descendant's) icon colour + pin state, and requests a sync.
     */
    fun renameFolder(dir: String, newName: String) {
        val vault = vaultFlow.value ?: return
        val trimmed = dir.trim('/')
        val newDir = vaultPath(trimmed.substringBeforeLast('/', ""), newName.trim().trim('/'))
        if (newDir == trimmed) {
            // Confirmed without changing the name — nothing to do, just close.
            viewModelScope.launch { _editEvents.emit(NotebookEditEvent.Succeeded) }
            return
        }
        viewModelScope.launch {
            val affected = affectedPaths(dir)
            val renamedTo = vault.withWriteLock { vault.renameFolder(dir, newName) }
            if (renamedTo != null) {
                attachments()?.let { lifecycle ->
                    val result = withContext(dispatchers.io) {
                        runCatching { lifecycle.moveFolderAttachments(trimmed, renamedTo) }.getOrNull()
                    }
                    if (result == null || result.failed > 0) {
                        _editEvents.emit(
                            NotebookEditEvent.Message(
                                (result?.failed ?: 1).let { UiText.plural(R.plurals.notebooks_folder_renamed_attachments_failed, it) }
                            )
                        )
                    }
                }
                affected.forEach { database.indexDao().removeNotebook(it) }
                settingsRepository.renameFolderStyle(dir, renamedTo)
                favoritesRepository?.rebaseFolder(trimmed, renamedTo)
                _editEvents.emit(NotebookEditEvent.Succeeded)
                sync.requestSync("folder renamed")
            } else {
                _editEvents.emit(
                    NotebookEditEvent.NameTaken(UiText.res(R.string.notebooks_folder_exists))
                )
            }
        }
    }

    /**
     * Permanently delete every `.org` file under [dir], drop their index rows,
     * clear the folder's icon colour + pin state, and request a sync.
     */
    fun deleteFolder(dir: String) {
        val vault = vaultFlow.value ?: return
        viewModelScope.launch {
            val affected = affectedPaths(dir)
            if (vault.withWriteLock { vault.deleteFolder(dir) } > 0) {
                attachments()?.let { lifecycle ->
                    withContext(dispatchers.io) { runCatching { lifecycle.deleteFolderAttachments(dir) } }
                }
                affected.forEach { database.indexDao().removeNotebook(it) }
                settingsRepository.deleteFolderStyle(dir)
                sync.requestSync("folder deleted")
            }
        }
    }

    /** The attach config the move and delete sheets name folders with; null when attach-dir bookkeeping is off. */
    fun attachConfig(): AttachConfig? = attachments()?.config

    /** Vault-relative paths of the notebooks currently indexed under [dir]. */
    private fun affectedPaths(dir: String): List<String> =
        (state.value as? NotebooksUiState.Loaded)?.notebooks
            ?.map { it.fileName }
            ?.filter { it.startsWith("$dir/") }
            .orEmpty()

    companion object {
        val Factory = factory {
            NotebooksViewModel(
                it.vault, it.database, it.settingsRepository, it.syncManager, it.dispatchers,
                attachments = { it.attachmentLifecycle() },
                favoritesRepository = it.favoritesRepository,
            )
        }
    }
}
