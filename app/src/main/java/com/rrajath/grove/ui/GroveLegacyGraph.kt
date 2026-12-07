package com.rrajath.grove.ui

import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraphBuilder
import com.rrajath.grove.settings.GroveSettings
import com.rrajath.grove.ui.AppViewModel
import com.rrajath.grove.ui.editor.EditIntroScreen
import com.rrajath.grove.ui.editor.EditNoteScreen
import com.rrajath.grove.ui.editor.EditPrefaceScreen
import com.rrajath.grove.ui.editor.EditRegion
import com.rrajath.grove.ui.editor.EditRegionScreen
import com.rrajath.grove.ui.editor.EditorViewModel
import com.rrajath.grove.ui.nav.DeepLinks
import com.rrajath.grove.ui.nav.Routes
import com.rrajath.grove.ui.nav.screen
import com.rrajath.grove.ui.screens.NotebooksScreen
import com.rrajath.grove.ui.screens.OutlineDisplayFlags
import com.rrajath.grove.ui.screens.OutlineScreen
import com.rrajath.grove.ui.screens.ReadFileScreen
import com.rrajath.grove.ui.screens.ReadNoteScreen
import com.rrajath.grove.ui.theme.grove
import com.rrajath.grove.ui.vault.NoteRef
import com.rrajath.grove.ui.vault.PendingEdit
import com.rrajath.grove.ui.vault.wholeFileLineLimitOverride
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

internal class GroveLegacyGraphDeps(
    val navController: androidx.navigation.NavHostController,
    val viewModel: AppViewModel,
    val settings: GroveSettings,
    val favorites: List<com.rrajath.grove.data.FavoriteNote>,
    val liveClock: com.rrajath.grove.ui.components.clock.LiveClock?,
    val openDrawer: () -> Unit,
    val openNotebooksHome: () -> Unit,
    val closeActivityOnExit: () -> Boolean,
    val setCloseActivityOnExit: (Boolean) -> Unit,
    val finishActivity: () -> Unit,
)

internal fun NavGraphBuilder.groveLegacyGraph(
    deps: GroveLegacyGraphDeps,
) {
    val navController = deps.navController
    val viewModel = deps.viewModel
    val settings = deps.settings
    val favorites = deps.favorites
    val liveClock = deps.liveClock
    val openNotebooksHome = deps.openNotebooksHome
            screen(Routes.NOTEBOOKS) {
                NotebooksScreen(
                    onOpenDrawer = deps.openDrawer,
                    onOpenSearch = { navController.navigate(Routes.search()) },
                    onOpenCapture = { navController.navigate(Routes.CAPTURE) },
                    // autoOpen: with Roam's "open small files as one note" on, a
                    // file under the line limit lands on the whole-file view instead.
                    onOpenNotebook = { id -> navController.navigate(Routes.outline(id, autoOpen = true)) },
                    onOpenConflict = { id -> navController.navigate(Routes.conflict(id)) },
                    liveClock = liveClock,
                    showClockBanner = settings.clockCardPlacement.onNotebooks,
                    onOpenClock = { clock ->
                        navController.navigate(Routes.note(NoteRef(clock.fileName, clock.lineIndex).encode()))
                    },
                    onClockOut = viewModel::clockOut,
                    onClockCancel = viewModel::cancelClock,
                )
            }
            screen(Routes.OUTLINE) { entry ->
                val notebookId = entry.arguments?.getString("notebookId").orEmpty()
                val narrowTo = entry.arguments?.getString("narrowTo")?.toIntOrNull()
                val autoOpen = entry.arguments?.getString("auto") == "true"
                val reveal = entry.arguments?.getString("reveal")?.toIntOrNull()
                val wholeFileLineLimit by wholeFileLineLimitOverride.collectAsState()
                OutlineScreen(
                    notebookId = notebookId,
                    narrowLineIndex = narrowTo,
                    revealLineIndex = reveal,
                    onBack = { navController.popBackStack() },
                    onViewFile = { fileName -> navController.navigate(Routes.file(fileName)) },
                    wholeFileLineLimit = wholeFileLineLimit,
                    autoOpenWholeFile = autoOpen && settings.roamFeaturesEnabled && settings.roamOpenWholeFile,
                    // Replace this outline entry, so Back from the file view returns
                    // to wherever the notebook was opened from, not to an outline
                    // the user never saw.
                    onAutoOpenWholeFile = { fileName ->
                        navController.navigate(Routes.file(fileName, settings.defaultNoteOpenMode.storageKey)) {
                            popUpTo(Routes.OUTLINE) { inclusive = true }
                        }
                    },
                    onWiden = {
                        navController.navigate(Routes.outline(notebookId)) {
                            popUpTo(Routes.OUTLINE) { inclusive = true }
                        }
                    },
                    // Pushed, not replaced: Back returns to the wider outline.
                    onNarrow = { line -> navController.navigate(Routes.outline(notebookId, narrowTo = line)) },
                    onOpenNote = { ref ->
                        // Always open in the mode configured in Settings.
                        navController.navigate(Routes.note(ref.encode(), settings.defaultNoteOpenMode.storageKey))
                    },
                    // A freshly created note opens straight in edit mode (blank heading).
                    onCreateNote = { ref -> navController.navigate(Routes.note(ref.encode(), "edit", isNew = true)) },
                    onSearchInNotebook = { navController.navigate(Routes.search(notebook = notebookId)) },
                    // The outline's ★ swipe action: OutlineScreen decides add vs. remove
                    // itself (it already resolves each row's favorite by customId to draw
                    // the star correctly) and, for adds, resolves a stable id first via
                    // viewModel.ensureStableId before calling onFavorite.
                    onFavorite = { fileName, lineIndex, title, customId ->
                        viewModel.addFavorite(fileName, lineIndex, title, customId)
                    },
                    onUnfavorite = { fileName, lineIndex, customId ->
                        viewModel.removeFavorite(fileName, lineIndex, customId)
                    },
                    favorites = remember(favorites, notebookId) { favoritesFor(favorites, notebookId) },
                    displayFlags = OutlineDisplayFlags(
                        tags = settings.showTagsInOutline,
                        timestamps = settings.showTimestampsInOutline,
                        keywords = settings.showKeywordsInOutline,
                    ),
                    onToggleDisplay = viewModel::setOutlineToggle,
                    showPreface = settings.showPreface,
                    showPropertyDrawers = settings.showPropertyDrawers,
                    showBacklinks = settings.roamFeaturesEnabled && settings.roamShowBacklinks,
                    onOpenPreface = { fileName -> navController.navigate(Routes.preface(fileName)) },
                    onOpenFileProperties = { fileName ->
                        navController.navigate(Routes.drawer(fileName, "fileProps"))
                    },
                )
            }
            screen(Routes.PREFACE) { entry ->
                val fileName = entry.arguments?.getString("fileName").orEmpty()
                EditPrefaceScreen(
                    fileName = fileName,
                    onBack = { navController.popBackStack() },
                    editModeFontSize = settings.editModeFontSize,
                    capitalizeHeadings = settings.capitalizeHeadings,
                    highlightCurrentLine = settings.highlightCurrentLine,
                    showLineNumbers = settings.showLineNumbers,
                )
            }
            screen(Routes.DRAWER) { entry ->
                val fileName = entry.arguments?.getString("fileName").orEmpty()
                val noteId = entry.arguments?.getString("noteId")
                val region = when (entry.arguments?.getString("kind")) {
                    "headingProps" -> EditRegion.HEADING_PROPERTIES
                    "headingLog" -> EditRegion.HEADING_LOGBOOK
                    else -> EditRegion.FILE_PROPERTIES
                }
                EditRegionScreen(
                    fileName = fileName,
                    region = region,
                    noteId = noteId,
                    onBack = { navController.popBackStack() },
                    editModeFontSize = settings.editModeFontSize,
                    capitalizeHeadings = settings.capitalizeHeadings,
                    highlightCurrentLine = settings.highlightCurrentLine,
                    showLineNumbers = settings.showLineNumbers,
                )
            }
            screen(Routes.BLOCK) { entry ->
                EditRegionScreen(
                    fileName = entry.arguments?.getString("fileName").orEmpty(),
                    region = EditRegion.BLOCK,
                    noteId = null,
                    blockLine = entry.arguments?.getString("line")?.toIntOrNull() ?: -1,
                    onBack = { navController.popBackStack() },
                    editModeFontSize = settings.editModeFontSize,
                    capitalizeHeadings = settings.capitalizeHeadings,
                    highlightCurrentLine = settings.highlightCurrentLine,
                    showLineNumbers = settings.showLineNumbers,
                )
            }
            screen(Routes.FILE) { entry ->
                val fileName = entry.arguments?.getString("fileName").orEmpty()
                // Local, not a nav argument, for the same reason as NOTE: the
                // Read/Edit toggle must not re-navigate.
                var mode by rememberSaveable(fileName) {
                    mutableStateOf(entry.arguments?.getString("mode") ?: "read")
                }
                // Hoisted, as on NOTE: the Read/Edit toggle never saves, so the
                // editor's unsaved buffer must outlive Edit mode for Read to render it.
                val editorViewModel: EditorViewModel = viewModel(factory = EditorViewModel.Factory)
                // Only this key at route scope, so typing doesn't recompose the route.
                val pendingKeyFlow = remember(editorViewModel) {
                    editorViewModel.state
                        .map { PendingEditKey(it.dirty, it.region, it.fileName, it.lineIndex) }
                        .distinctUntilChanged()
                }
                val pendingKey by pendingKeyFlow.collectAsStateWithLifecycle(
                    initialValue = PendingEditKey(dirty = false, region = null, fileName = "", lineIndex = -1),
                )
                val hasPendingEdit = pendingKey.dirty && pendingKey.region == EditRegion.WHOLE_FILE &&
                    pendingKey.fileName == fileName
                val leaveVia: (() -> Unit) -> Unit = { exit ->
                    if (hasPendingEdit) editorViewModel.save(onSaved = exit) else exit()
                }
                val leaveRead: () -> Unit = { leaveVia { navController.popBackStack() } }
                androidx.activity.compose.BackHandler(enabled = mode == "read" && hasPendingEdit) { leaveRead() }
                if (mode == "edit") {
                    // The whole buffer in one editor. Back returns to the file's
                    // Read view (mirroring the intro editor), never straight out.
                    EditRegionScreen(
                        fileName = fileName,
                        region = EditRegion.WHOLE_FILE,
                        noteId = null,
                        onBack = { mode = "read" },
                        onSwitchToRead = { mode = "read" },
                        editModeFontSize = settings.editModeFontSize,
                        capitalizeHeadings = settings.capitalizeHeadings,
                        highlightCurrentLine = settings.highlightCurrentLine,
                        showLineNumbers = settings.showLineNumbers,
                        showBacklinks = settings.roamFeaturesEnabled && settings.roamShowBacklinks,
                        roamSuggestionsEnabled = settings.roamSuggestionsActive,
                        onOpenNote = { target -> navController.navigate(Routes.note(target.encode())) },
                        viewModel = editorViewModel,
                    )
                } else {
                    // The buffer itself only here, where Read renders it.
                    val editorState by editorViewModel.state.collectAsStateWithLifecycle()
                    val pendingEdit = if (hasPendingEdit) {
                        PendingEdit(editorState.fileName, 0, editorState.buffer, wholeFile = true)
                    } else {
                        null
                    }
                    ReadFileScreen(
                        fileName = fileName,
                        onBack = leaveRead,
                        onEdit = { mode = "edit" },
                        onOpenNote = { target -> navController.navigate(Routes.note(target.encode())) },
                        // Explicit outline (no autoOpen): the filename tap must land
                        // on the outline even when this file would auto-open whole.
                        onOpenOutline = { target -> navController.navigate(Routes.outline(target)) },
                        onOpenNotebooks = { leaveVia(openNotebooksHome) },
                        onOpenDrawer = { kind, drawerRef ->
                            navController.navigate(Routes.drawer(drawerRef.fileName, kind, drawerRef.encode()))
                        },
                        onOpenBlock = { target, line -> navController.navigate(Routes.block(target, line)) },
                        onOpenPreface = { target -> navController.navigate(Routes.preface(target)) },
                        onOpenFileProperties = { target ->
                            navController.navigate(Routes.drawer(target, "fileProps"))
                        },
                        onOpenImage = { path, name -> navController.navigate(Routes.attachmentViewer(path, name)) },
                        showPreface = settings.showPreface,
                        showPropertyDrawers = settings.showPropertyDrawers,
                        showBacklinks = settings.roamFeaturesEnabled && settings.roamShowBacklinks,
                        readModeFontSize = settings.readModeFontSize,
                        favorites = remember(favorites, fileName) { favoritesFor(favorites, fileName) },
                        pendingEdit = pendingEdit,
                        onPendingBufferChanged = editorViewModel::onBufferChangedExternally,
                        onPendingPersisted = editorViewModel::onBufferPersistedElsewhere,
                        onSavePending = { editorViewModel.save() },
                    )
                }
            }
            // Date-to-date navigation (swipe / nav pill / Today / date picker) happens
            // inside DailyNoteScreen, not by re-navigating this route, so the route's
            // {date} is only the day it opens on.
            screen(Routes.DAILIES) { entry ->
                val dateArg = entry.arguments?.getString("date")
                val date = dateArg?.let { runCatching { java.time.LocalDate.parse(it) }.getOrNull() }
                    ?: java.time.LocalDate.now()
                com.rrajath.grove.ui.dailies.DailyNoteScreen(
                    initialDate = date,
                    onBack = { navController.popBackStack() },
                    onOpenNote = { target -> navController.navigate(Routes.note(target.encode())) },
                    onOpenOutline = { target -> navController.navigate(Routes.outline(target)) },
                    showBacklinks = settings.roamFeaturesEnabled && settings.roamShowBacklinks,
                    roamSuggestionsEnabled = settings.roamSuggestionsActive,
                    showPreface = settings.showPreface,
                    showPropertyDrawers = settings.showPropertyDrawers,
                    readModeFontSize = settings.readModeFontSize,
                    editModeFontSize = settings.editModeFontSize,
                    capitalizeHeadings = settings.capitalizeHeadings,
                    highlightCurrentLine = settings.highlightCurrentLine,
                    showLineNumbers = settings.showLineNumbers,
                    onOpenImage = { path, name -> navController.navigate(Routes.attachmentViewer(path, name)) },
                )
            }
            screen(
                Routes.NOTE,
                deepLinks = DeepLinks.navDeepLinks(Routes.NOTE),
            ) { entry ->
                val noteId = entry.arguments?.getString("noteId").orEmpty()
                val isNew = entry.arguments?.getString("isNew") == "true"
                val autoFocusEditor = entry.arguments?.getString("focus") == "true"
                val titleFirst = entry.arguments?.getString("titleFirst") == "true"
                val clockInOnOpen = entry.arguments?.getString("clockIn") == "true"
                val revealLine = entry.arguments?.getString("revealLine")?.toIntOrNull()
                val ref = NoteRef.decode(noteId)
                if (ref == null) {
                    navController.popBackStack()
                } else {
                    // A bloom://note/{id} deep link opened straight from a widget
                    // tap or notification, with no real prior navigation on the
                    // back stack (see "hasNoRealBackStack" above), puts this
                    // Activity's back stack under this entry to NOTEBOOKS --
                    // Navigation's deep-link synthesis, not anywhere the user
                    // actually visited -- so leaving this note by popping would
                    // surface the Notebooks list instead of returning to the
                    // widget/home screen the task was opened from. Mirrors
                    // closeActivityOnExit's use for CAPTURE/CAPTURE_TEMPLATE above.
                    // Cleared (like TEMPLATE's "Manage templates" escape hatch)
                    // the moment the user deliberately navigates further into the
                    // app from here, so a later back only exits the app for this
                    // one direct landing, not for anything pushed on top of it.
                    androidx.compose.runtime.DisposableEffect(Unit) {
                        onDispose { deps.setCloseActivityOnExit(false) }
                    }
                    val leaveNote: () -> Unit = {
                        if (deps.closeActivityOnExit()) deps.finishActivity() else navController.popBackStack()
                    }
                    // Local, not a nav argument: switching read <-> edit for this
                    // same note must not re-navigate, or it re-triggers the full-screen
                    // enter/exit transition meant for moving between distinct screens.
                    var mode by rememberSaveable(noteId) {
                        mutableStateOf(entry.arguments?.getString("mode") ?: "read")
                    }
                    // Line of the subheading double-tapped in read mode, if any; carried
                    // alongside `mode` (not a nav arg) so the mode toggle keeps not
                    // re-navigating/re-triggering the enter/exit transition.
                    var editTargetLine by rememberSaveable(noteId) { mutableStateOf<Int?>(null) }
                    // Hoisted so read mode can see what the editor is holding: the
                    // Read/Edit toggle writes nothing, so an unsaved buffer has to
                    // survive the switch and be rendered by read mode (PendingEdit).
                    // Same ViewModelStore (this back-stack entry) as the one
                    // EditNoteScreen would create for itself.
                    val editorViewModel: EditorViewModel = viewModel(factory = EditorViewModel.Factory)
                    // Only this key is collected at route scope (see PendingEditKey):
                    // typing changes editorState.buffer on every keystroke, but not
                    // dirty/region/fileName/lineIndex, so this route no longer
                    // recomposes while the user types in edit mode.
                    val pendingEditKeyFlow = remember(editorViewModel) {
                        editorViewModel.state
                            .map { PendingEditKey(it.dirty, it.region, it.fileName, it.lineIndex) }
                            .distinctUntilChanged()
                    }
                    val pendingKey by pendingEditKeyFlow.collectAsStateWithLifecycle(
                        initialValue = PendingEditKey(dirty = false, region = null, fileName = "", lineIndex = -1),
                    )
                    val hasPendingEdit = pendingKey.dirty && pendingKey.region == null &&
                        pendingKey.fileName == ref.fileName && !ref.isIntro
                    // Leaving the note flushes any pending read-mode buffer. A
                    // brand-new blank heading is discarded; no save prompt.
                    val leaveTo: (() -> Unit) -> Unit = { exit ->
                        when {
                            isNew && editorViewModel.isCurrentHeadingBlank() &&
                                !editorViewModel.currentHeadingHasBody() ->
                                editorViewModel.deleteSubtree(
                                    onRefused = { mode = "edit" },
                                    onDeleted = exit,
                                )
                            hasPendingEdit -> editorViewModel.save(onSaved = exit)
                            else -> exit()
                        }
                    }
                    val leaveRead: () -> Unit = { leaveTo(leaveNote) }
                    androidx.activity.compose.BackHandler(
                        enabled = deps.closeActivityOnExit() || (mode == "read" &&
                            (hasPendingEdit || (isNew && editorViewModel.isCurrentHeadingBlank()))),
                    ) { leaveRead() }
                    if (mode == "edit" && ref.isIntro) {
                        // The intro has no heading to edit as a subtree: its editor is
                        // scoped to just that content, since the preface and the file's
                        // property drawer have editors of their own. Back returns to the
                        // intro read view.
                        EditIntroScreen(
                            fileName = ref.fileName,
                            onBack = { mode = "read" },
                            editModeFontSize = settings.editModeFontSize,
                            capitalizeHeadings = settings.capitalizeHeadings,
                            highlightCurrentLine = settings.highlightCurrentLine,
                            showLineNumbers = settings.showLineNumbers,
                        )
                    } else if (mode == "edit") {
                        EditNoteScreen(
                            noteRef = ref,
                            isNewNote = isNew,
                            autoFocus = autoFocusEditor,
                            initialCursorLine = editTargetLine,
                            editModeFontSize = settings.editModeFontSize,
                            newNoteCursor = settings.newNoteCursor,
                            titleAtEnd = titleFirst,
                            capitalizeHeadings = settings.capitalizeHeadings,
                            highlightCurrentLine = settings.highlightCurrentLine,
                            showLineNumbers = settings.showLineNumbers,
                            roamSuggestionsEnabled = settings.roamSuggestionsActive,
                            onBack = leaveNote,
                            onSwitchToRead = { editTargetLine = null; mode = "read" },
                            viewModel = editorViewModel,
                        )
                    } else {
                        // The full buffer is only ever needed here, to splice the
                        // unsaved edit into the read-mode render — collected here
                        // rather than at route scope so typing in edit mode (where
                        // this branch isn't composed) can't trigger it.
                        val editorState by editorViewModel.state.collectAsStateWithLifecycle()
                        val pendingEdit = if (hasPendingEdit) {
                            PendingEdit(editorState.fileName, editorState.lineIndex, editorState.buffer)
                        } else {
                            null
                        }
                        ReadNoteScreen(
                            noteRef = ref,
                            clockInOnOpen = clockInOnOpen,
                            revealBodyLine = revealLine,
                            onOpenImage = { path, name -> navController.navigate(Routes.attachmentViewer(path, name)) },
                            onBack = leaveRead,
                            pendingEdit = pendingEdit,
                            onPendingBufferChanged = editorViewModel::onBufferChangedExternally,
                            onPendingPersisted = editorViewModel::onBufferPersistedElsewhere,
                            onSavePending = {
                                if (!editorViewModel.isCurrentHeadingBlank()) {
                                    editorViewModel.save()
                                }
                            },
                            onOpenNote = { target -> navController.navigate(Routes.note(target.encode())) },
                            onOpenOutline = { fileName -> navController.navigate(Routes.outline(fileName, autoOpen = true)) },
                            onEdit = { targetLine -> editTargetLine = targetLine; mode = "edit" },
                            // null (file breadcrumb) opens the full outline; a heading's
                            // line index narrows the outline to that heading's subtree.
                            onOpenBreadcrumb = { targetLine ->
                                navController.navigate(Routes.outline(ref.fileName, targetLine))
                            },
                            onOpenNotebooks = { leaveTo(openNotebooksHome) },
                            onOpenDrawer = { kind, drawerRef ->
                                navController.navigate(Routes.drawer(drawerRef.fileName, kind, drawerRef.encode()))
                            },
                            onOpenBlock = { fileName, line ->
                                navController.navigate(Routes.block(fileName, line))
                            },
                            showPropertyDrawers = settings.showPropertyDrawers,
                            readModeFontSize = settings.readModeFontSize,
                            favorites = remember(favorites, ref.fileName) { favoritesFor(favorites, ref.fileName) },
                            // The intro just got a blank heading (a metadata action
                            // needed one); re-open the file at that heading so it
                            // continues as an ordinary note, replacing this entry.
                            onPromotedToHeading = { line ->
                                navController.navigate(
                                    Routes.note(NoteRef(ref.fileName, line).encode(), mode = "read")
                                ) {
                                    popUpTo(entry.destination.route ?: Routes.NOTE) { inclusive = true }
                                }
                            },
                        )
                    }
                }
            }

}

/** Favorites scoped to [fileName], for resolving each row's ★ by customId rather than raw line index. */
private fun favoritesFor(
    favorites: List<com.rrajath.grove.data.FavoriteNote>,
    fileName: String,
): List<com.rrajath.grove.data.FavoriteNote> = favorites.filter { it.fileName == fileName }
