package com.rrajath.grove.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.flareins.engine.Engine
import com.rrajath.grove.R
import com.rrajath.grove.ui.agenda.AgendaScreen
import com.rrajath.grove.ui.components.GroveTopBar
import com.rrajath.grove.ui.components.SegmentedControl
import com.rrajath.grove.ui.components.searchIcon
import com.rrajath.grove.ui.components.settingsIcon
import com.rrajath.grove.ui.screens.IconGlyph
import com.rrajath.grove.ui.theme.grove
import com.rrajath.grove.ui.vault.NoteRef

/**
 * FlareIns home: the task agenda and the notes list live behind one top-bar
 * segmented control. Deliberately no drawer, no Notebooks → Outline hop: the
 * app opens on the agenda and every module switch is one tap.
 */
@Composable
fun HomeScreen(
    notesEngine: () -> Engine,
    onOpenTask: (NoteRef) -> Unit,
    onAddTask: (text: String, scheduledToday: Boolean) -> Unit,
    onOpenNote: (String) -> Unit,
    onEditNote: (String) -> Unit,
    onOpenSync: () -> Unit,
    onNewNote: () -> Unit,
    onOpenSearch: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val c = MaterialTheme.grove
    var tab by rememberSaveable { mutableIntStateOf(0) }

    Column(Modifier.fillMaxSize().background(c.bg)) {
        GroveTopBar(
            leading = {
                Text(
                    stringResource(R.string.app_name),
                    style = MaterialTheme.typography.titleLarge,
                    color = c.ink,
                    modifier = Modifier.padding(start = 8.dp),
                )
            },
            title = {
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    SegmentedControl(
                        options = listOf(
                            stringResource(R.string.nav_tasks),
                            stringResource(R.string.nav_notes),
                        ),
                        selectedIndex = tab,
                        onSelect = { tab = it },
                        modifier = Modifier.width(156.dp),
                    )
                }
            },
            actions = {
                if (tab == 1) {
                    IconGlyph(
                        Icons.Outlined.Sync,
                        contentDescription = stringResource(R.string.note_sync),
                        onClick = onOpenSync,
                    )
                }
                IconGlyph(
                    searchIcon(),
                    contentDescription = stringResource(R.string.nav_search),
                    onClick = onOpenSearch,
                )
                IconGlyph(
                    settingsIcon(),
                    contentDescription = stringResource(R.string.nav_settings),
                    onClick = onOpenSettings,
                )
            },
        )

        Box(Modifier.weight(1f).fillMaxWidth()) {
            when (tab) {
                0 -> AgendaScreen(
                    onBack = {},
                    onOpenNote = onOpenTask,
                    showBack = false,
                )
                else -> NotesHomeScreen(
                    engine = notesEngine,
                    onOpenNote = onOpenNote,
                    onEditNote = onEditNote,
                    onNewNote = onNewNote,
                )
            }
        }
        if (tab == 0) {
            TaskQuickAddBar(onAdd = onAddTask)
        }
    }
}
