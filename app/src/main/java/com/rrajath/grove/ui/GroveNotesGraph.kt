package com.rrajath.grove.ui

import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraphBuilder
import com.rrajath.grove.GroveApplication
import com.rrajath.grove.R
import com.rrajath.grove.ui.AppViewModel
import com.rrajath.grove.ui.home.HomeScreen
import com.rrajath.grove.ui.nav.Routes
import com.rrajath.grove.ui.nav.screen
import com.rrajath.grove.notesfeature.ui.notes.NoteEditorScreen
import com.rrajath.grove.notesfeature.ui.notes.NoteReaderScreen
import com.rrajath.grove.notesfeature.ui.notes.NotesSearchScreen
import com.rrajath.grove.notesfeature.ui.notes.createNote
import com.rrajath.grove.notesfeature.ui.notes.deleteNote
import com.rrajath.grove.notesfeature.ui.notes.renameNote
import com.rrajath.grove.ui.settings.NotesSyncSettingsScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal fun NavGraphBuilder.groveNotesGraph(
    navController: androidx.navigation.NavHostController,
    app: GroveApplication,
    viewModel: AppViewModel,
    moduleTab: () -> Int,
    scope: kotlinx.coroutines.CoroutineScope,
) {
            screen(Routes.HOME) {
                val checkinsStore by app.checkinsStore.collectAsStateWithLifecycle()
                val accountStore by app.accountStore.collectAsStateWithLifecycle()
                HomeScreen(
                    notesEngine = { app.notesEngine },
                    dispatchers = app.dispatchers,
                    onOpenTask = { ref ->
                        navController.navigate(Routes.note(ref.encode(), "edit", focus = true))
                    },
                    onNewTask = viewModel::createTaskHeading,
                    onOpenNote = { path -> navController.navigate(Routes.mdNote(path)) },
                    onEditNote = { path -> navController.navigate(Routes.mdNote(path, edit = true)) },
                    onNewNote = {
                        scope.launch {
                            val path = withContext(Dispatchers.IO) {
                                runCatching {
                                    createNote(app.notesEngine, directory = app.notesDirRelative)
                                }.getOrNull()
                            }
                            if (path != null) {
                                navController.navigate(Routes.mdNote(path, edit = true, isNew = true))
                            }
                        }
                    },
                    selectedTab = moduleTab(),
                    checkinsStore = checkinsStore,
                    onOpenCheckin = { fileName ->
                        navController.navigate(Routes.checkin(fileName))
                    },
                    accountStore = accountStore,
                    onOpenAccountStats = {
                        navController.navigate(Routes.ACCOUNT_STATS) {
                            launchSingleTop = true
                        }
                    },
                )
            }
            screen(Routes.MD_NOTE) { entry ->
                val path = entry.arguments?.getString("path").orEmpty()
                val editing = entry.arguments?.getString("mode") == "edit"
                val newNote = entry.arguments?.getString("isNew") == "true"
                if (editing) {
                    NoteEditorScreen(
                        engine = app.notesEngine,
                        path = path,
                        isNew = newNote,
                        onBack = { navController.popBackStack() },
                        onPreview = { navController.navigate(Routes.mdNote(path)) },
                        onRename = { newTitle ->
                            scope.launch {
                                val newPath = withContext(Dispatchers.IO) {
                                    runCatching { renameNote(app.notesEngine, path, newTitle) }.getOrNull()
                                }
                                when {
                                    newPath == null -> android.widget.Toast.makeText(
                                        app,
                                        R.string.note_rename_failed,
                                        android.widget.Toast.LENGTH_SHORT,
                                    ).show()
                                    newPath != path -> navController.navigate(
                                        Routes.mdNote(newPath, edit = true, isNew = newNote),
                                    ) {
                                        popUpTo(Routes.MD_NOTE) { inclusive = true }
                                    }
                                }
                            }
                        },
                        onDelete = { deleteAttachments ->
                            scope.launch {
                                val deleted = withContext(Dispatchers.IO) {
                                    runCatching { deleteNote(app.notesEngine, path, deleteAttachments) }.isSuccess
                                }
                                if (deleted) {
                                    navController.popBackStack()
                                } else {
                                    android.widget.Toast.makeText(
                                        app,
                                        R.string.note_delete_failed,
                                        android.widget.Toast.LENGTH_SHORT,
                                    ).show()
                                }
                            }
                        },
                    )
                } else {
                    NoteReaderScreen(
                        engine = app.notesEngine,
                        path = path,
                        onBack = { navController.popBackStack() },
                        onEdit = { navController.navigate(Routes.mdNote(path, edit = true)) },
                        onOpenNote = { target -> navController.navigate(Routes.mdNote(target)) },
                        onRename = { newTitle ->
                            scope.launch {
                                val newPath = withContext(Dispatchers.IO) {
                                    runCatching { renameNote(app.notesEngine, path, newTitle) }.getOrNull()
                                }
                                when {
                                    newPath == null -> android.widget.Toast.makeText(
                                        app,
                                        R.string.note_rename_failed,
                                        android.widget.Toast.LENGTH_SHORT,
                                    ).show()
                                    newPath != path -> navController.navigate(Routes.mdNote(newPath)) {
                                        popUpTo(Routes.MD_NOTE) { inclusive = true }
                                    }
                                }
                            }
                        },
                        onDelete = { deleteAttachments ->
                            scope.launch {
                                val deleted = withContext(Dispatchers.IO) {
                                    runCatching { deleteNote(app.notesEngine, path, deleteAttachments) }.isSuccess
                                }
                                if (deleted) {
                                    navController.popBackStack()
                                } else {
                                    android.widget.Toast.makeText(
                                        app,
                                        R.string.note_delete_failed,
                                        android.widget.Toast.LENGTH_SHORT,
                                    ).show()
                                }
                            }
                        },
                    )
                }
            }
            screen(Routes.SETTINGS_NOTES_SYNC) {
                NotesSyncSettingsScreen(
                    service = app.notesSync,
                    settings = app.notesSyncSettings,
                    conflicts = app.notesConflictManager,
                    onBack = { navController.popBackStack() },
                )
            }
            screen(Routes.NOTES_SEARCH) { entry ->
                NotesSearchScreen(
                    engine = app.notesEngine,
                    initialQuery = entry.arguments?.getString("q"),
                    onBack = { navController.popBackStack() },
                    onOpenNote = { path -> navController.navigate(Routes.mdNote(path)) },
                    dispatchers = app.dispatchers,
                )
            }
}
