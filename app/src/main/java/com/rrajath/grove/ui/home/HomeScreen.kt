package com.rrajath.grove.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.flareins.engine.Engine
import androidx.lifecycle.viewmodel.compose.viewModel
import com.rrajath.grove.coremodel.AppDispatchers
import com.rrajath.grove.notesfeature.ui.home.NotesHomeScreen
import com.rrajath.grove.ui.agenda.AgendaViewModelFactory
import com.rrajath.grove.coreui.ui.theme.grove
import com.rrajath.grove.accountfeature.account.AccountHomeScreen
import com.rrajath.grove.checkinfeature.checkin.CheckinsHomeScreen
import com.rrajath.grove.taskeditor.ui.vault.NoteRef
import com.rrajath.grove.coreorg.vault.FileStore

/**
 * FlareIns home content: the state-based task list and the notes list. The
 * Tasks/Notes switch and the other actions live in the app-level top bar, which
 * stays on screen for every route.
 */
@Composable
fun HomeScreen(
    notesEngine: () -> Engine,
    onOpenTask: (NoteRef) -> Unit,
    onNewTask: () -> Unit,
    onOpenNote: (String) -> Unit,
    onEditNote: (String) -> Unit,
    onNewNote: () -> Unit,
    selectedTab: Int,
    checkinsStore: FileStore?,
    onOpenCheckin: (String) -> Unit,
    accountStore: FileStore?,
    onOpenAccountStats: () -> Unit,
    dispatchers: AppDispatchers = AppDispatchers(),
) {
    val c = MaterialTheme.grove
    val tab = selectedTab

    Column(Modifier.fillMaxSize().background(c.bg)) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when (tab) {
                0 -> TasksHomeScreen(
                    viewModel = viewModel(factory = AgendaViewModelFactory),
                    onOpenTask = onOpenTask,
                    onNewTask = onNewTask,
                )
                2 -> {
                    if (checkinsStore == null) {
                        Box(Modifier.fillMaxSize())
                    } else {
                        CheckinsHomeScreen(
                            store = checkinsStore,
                            onOpenProject = onOpenCheckin,
                        )
                    }
                }
                3 -> {
                    if (accountStore == null) {
                        Box(Modifier.fillMaxSize())
                    } else {
                        AccountHomeScreen(
                            store = accountStore,
                            onOpenStats = onOpenAccountStats,
                        )
                    }
                }
                else -> NotesHomeScreen(
                    engine = notesEngine,
                    dispatchers = dispatchers,
                    onOpenNote = onOpenNote,
                    onEditNote = onEditNote,
                    onNewNote = onNewNote,
                )
            }
        }
    }
}
