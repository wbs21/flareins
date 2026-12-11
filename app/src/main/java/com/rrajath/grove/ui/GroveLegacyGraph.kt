package com.rrajath.grove.ui

import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraphBuilder
import com.rrajath.grove.coremodel.settings.GroveSettings
import com.rrajath.grove.taskeditor.ui.editor.EditIntroScreen
import com.rrajath.grove.taskeditor.ui.editor.EditNoteScreen
import com.rrajath.grove.taskeditor.ui.editor.EditorViewModel
import com.rrajath.grove.taskeditor.ui.editor.deleteSubtree
import com.rrajath.grove.taskeditor.ui.editor.save
import com.rrajath.grove.ui.nav.DeepLinks
import com.rrajath.grove.ui.nav.Routes
import com.rrajath.grove.ui.nav.screen
import com.rrajath.grove.taskeditor.ui.screens.ReadNoteScreen
import com.rrajath.grove.taskeditor.ui.vault.DocumentViewModel
import com.rrajath.grove.taskeditor.ui.vault.NoteRef
import com.rrajath.grove.taskeditor.ui.vault.PendingEdit
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

internal class GroveLegacyGraphDeps(
    val navController: androidx.navigation.NavHostController,
    val settings: GroveSettings,
    val closeActivityOnExit: () -> Boolean,
    val setCloseActivityOnExit: (Boolean) -> Unit,
    val finishActivity: () -> Unit,
)

/**
 * The task `.org` note editor. FlareIns opens it from the agenda's task detail
 * sheet; it is a plain read/edit surface with no FlareIns Notebooks/Outline/Drawer
 * navigation around it.
 */
internal fun NavGraphBuilder.groveLegacyGraph(
    deps: GroveLegacyGraphDeps,
) {
    val navController = deps.navController
    val settings = deps.settings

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
            TaskEditorAttachEnvironmentProvider {
            DisposableEffect(Unit) {
                onDispose { deps.setCloseActivityOnExit(false) }
            }
            val leaveNote: () -> Unit = {
                if (deps.closeActivityOnExit()) deps.finishActivity() else navController.popBackStack()
            }
            var mode by rememberSaveable(noteId) {
                mutableStateOf(entry.arguments?.getString("mode") ?: "read")
            }
            var editTargetLine by rememberSaveable(noteId) { mutableStateOf<Int?>(null) }
            val editorViewModel: EditorViewModel = viewModel(factory = editorViewModelFactory())
            val documentViewModel: DocumentViewModel = viewModel(factory = documentViewModelFactory())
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
                EditIntroScreen(
                    fileName = ref.fileName,
                    onBack = { mode = "read" },
                    editModeFontSize = settings.editModeFontSize,
                    capitalizeHeadings = settings.capitalizeHeadings,
                    highlightCurrentLine = settings.highlightCurrentLine,
                    showLineNumbers = settings.showLineNumbers,
                    viewModel = editorViewModel,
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
                    onBack = leaveNote,
                    onSwitchToRead = { editTargetLine = null; mode = "read" },
                    viewModel = editorViewModel,
                    refileViewModel = documentViewModel,
                )
            } else {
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
                    onBack = leaveRead,
                    pendingEdit = pendingEdit,
                    onPendingBufferChanged = editorViewModel::onBufferChangedExternally,
                    onPendingPersisted = editorViewModel::onBufferPersistedElsewhere,
                    onSavePending = {
                        if (!editorViewModel.isCurrentHeadingBlank()) {
                            editorViewModel.save()
                        }
                    },
                    viewModel = documentViewModel,
                    onOpenNote = { target -> navController.navigate(Routes.note(target.encode())) },
                    onEdit = { targetLine -> editTargetLine = targetLine; mode = "edit" },
                    showPropertyDrawers = settings.showPropertyDrawers,
                    readModeFontSize = settings.readModeFontSize,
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
}
