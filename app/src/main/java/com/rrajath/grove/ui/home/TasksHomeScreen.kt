package com.rrajath.grove.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.outlined.Circle
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.rrajath.grove.R
import com.rrajath.grove.agendafeature.ui.agenda.AgendaViewModel
import com.rrajath.grove.agendafeature.ui.agenda.StatusTask
import com.rrajath.grove.agendafeature.ui.agenda.TaskStatusState
import com.rrajath.grove.agendafeature.ui.agenda.TaskStatusTab
import com.rrajath.grove.coreui.ui.components.GroveUndoSnackbar
import com.rrajath.grove.coreui.ui.theme.PlexMono
import com.rrajath.grove.coreui.ui.theme.PlexSans
import com.rrajath.grove.coreui.ui.theme.grove
import com.rrajath.grove.taskeditor.ui.vault.NoteRef

/** Tasks tab: the vault's TODO/DOING/DONE tasks, filtered by state rather than by date. */
@Composable
fun TasksHomeScreen(
    viewModel: AgendaViewModel,
    onOpenTask: (NoteRef) -> Unit,
    onNewTask: () -> Unit,
) {
    val state by viewModel.taskStatus.collectAsStateWithLifecycle()
    val snack by viewModel.snack.collectAsStateWithLifecycle()
    val c = MaterialTheme.grove

    Box(Modifier.fillMaxSize().background(c.bg)) {
        Column(Modifier.fillMaxSize()) {
            TaskStatusTabs(state = state, onSelect = viewModel::setTaskStatusTab)
            if (state.rows.isEmpty()) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(top = 64.dp, start = 24.dp, end = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        stringResource(R.string.tasks_empty),
                        fontFamily = PlexSans,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 15.sp,
                        color = c.ink,
                    )
                    Text(
                        stringResource(R.string.tasks_empty_hint),
                        fontFamily = PlexSans,
                        fontSize = 13.sp,
                        color = c.ink2,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
            } else {
                var expandedKey by remember { mutableStateOf<String?>(null) }
                LazyColumn(
                    Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 96.dp),
                ) {
                    items(
                        state.rows,
                        key = { task -> "${task.meta.fileName}@${task.meta.lineIndex}" },
                    ) { task ->
                        val key = "${task.meta.fileName}@${task.meta.lineIndex}"
                        StatusTaskRow(
                            task = task,
                            expanded = expandedKey == key,
                            onToggleExpanded = {
                                expandedKey = if (expandedKey == key) null else key
                            },
                            onToggleDone = {
                                viewModel.toggleDone(
                                    task.meta.fileName,
                                    task.meta.lineIndex,
                                    task.meta.title,
                                )
                            },
                            onDoing = {
                                expandedKey = null
                                viewModel.markDoing(
                                    task.meta.fileName,
                                    task.meta.lineIndex,
                                    task.meta.title,
                                )
                            },
                            onEdit = {
                                expandedKey = null
                                onOpenTask(
                                    NoteRef(
                                        task.meta.fileName,
                                        task.meta.lineIndex,
                                        task.meta.customId,
                                    ),
                                )
                            },
                        )
                    }
                }
            }
        }
        Box(
            Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 18.dp, bottom = 24.dp)
                .size(56.dp)
                .clip(RoundedCornerShape(19.dp))
                .background(c.accent)
                .clickable(onClick = onNewTask),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.Default.Add,
                contentDescription = stringResource(R.string.tasks_new),
                tint = c.accentInk,
                modifier = Modifier.size(24.dp),
            )
        }
        GroveUndoSnackbar(
            snack = snack,
            onUndo = viewModel::undo,
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 16.dp),
        )
    }
}

@Composable
private fun TaskStatusTabs(
    state: TaskStatusState,
    onSelect: (TaskStatusTab) -> Unit,
) {
    val c = MaterialTheme.grove
    val labels = mapOf(
        TaskStatusTab.TODO to stringResource(R.string.tasks_tab_todo),
        TaskStatusTab.DOING to stringResource(R.string.tasks_tab_doing),
        TaskStatusTab.DONE to stringResource(R.string.tasks_tab_done),
        TaskStatusTab.ALL to stringResource(R.string.tasks_tab_all),
    )
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 10.dp)
            .clip(RoundedCornerShape(11.dp))
            .background(c.surface2)
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        TaskStatusTab.entries.forEach { tab ->
            val active = tab == state.tab
            Box(
                Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (active) c.surface3 else Color.Transparent)
                    .clickable { onSelect(tab) }
                    .padding(horizontal = 2.dp, vertical = 7.dp),
                contentAlignment = Alignment.Center,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        labels.getValue(tab),
                        fontFamily = PlexSans,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 11.5.sp,
                        color = if (active) c.ink else c.ink3,
                    )
                    val count = state.counts[tab] ?: 0
                    if (count > 0) {
                        Text(
                            count.toString(),
                            fontFamily = PlexMono,
                            fontSize = 10.sp,
                            color = if (active) c.accent else c.ink3,
                            modifier = Modifier.padding(start = 3.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun StatusTaskRow(
    task: StatusTask,
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    onToggleDone: () -> Unit,
    onDoing: () -> Unit,
    onEdit: () -> Unit,
) {
    val c = MaterialTheme.grove
    val meta = task.meta
    val done = task.status == TaskStatusTab.DONE
    Column(Modifier.fillMaxWidth()) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onToggleExpanded)
            .padding(horizontal = 14.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(30.dp).clip(CircleShape).clickable(onClick = onToggleDone),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                if (done) Icons.Filled.CheckCircle else Icons.Outlined.Circle,
                contentDescription = stringResource(R.string.task_detail_complete),
                tint = when (task.status) {
                    TaskStatusTab.TODO -> c.synTodo
                    TaskStatusTab.DOING -> c.synKw
                    TaskStatusTab.DONE -> c.green
                    TaskStatusTab.ALL -> c.ink2
                },
                modifier = Modifier.size(20.dp),
            )
        }
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val keywordColor = when (task.status) {
                    TaskStatusTab.TODO -> c.synTodo
                    TaskStatusTab.DOING -> c.synKw
                    TaskStatusTab.DONE -> c.synDone
                    TaskStatusTab.ALL -> c.ink2
                }
                meta.keyword?.let { keyword ->
                    Text(
                        keyword,
                        fontFamily = PlexMono,
                        fontSize = 9.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = keywordColor,
                        modifier = Modifier
                            .clip(RoundedCornerShape(5.dp))
                            .background(keywordColor.copy(alpha = 0.12f))
                            .padding(horizontal = 5.dp, vertical = 2.dp),
                    )
                    Spacer(Modifier.width(7.dp))
                }
                Text(
                    meta.title,
                    fontFamily = PlexSans,
                    fontSize = 14.5.sp,
                    color = if (done) c.ink3 else c.ink,
                    textDecoration = if (done) TextDecoration.LineThrough else null,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
            val details = buildList {
                meta.scheduled?.let { add(it.removeSurrounding("<", ">").removeSurrounding("[", "]")) }
                meta.deadline?.let { add("⚑ " + it.removeSurrounding("<", ">").removeSurrounding("[", "]")) }
                add(meta.fileName.substringAfterLast('/'))
            }.joinToString("  ")
            Text(
                details,
                fontFamily = PlexMono,
                fontSize = 10.5.sp,
                color = c.ink3,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 3.dp),
            )
        }
    }
    if (expanded) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = 52.dp, end = 14.dp, bottom = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            TaskAction(stringResource(R.string.tasks_action_doing), onDoing)
            TaskAction(stringResource(R.string.tasks_action_done), onToggleDone)
            TaskAction(stringResource(R.string.tasks_action_edit), onEdit)
        }
    }
    }
}

@Composable
private fun TaskAction(label: String, onClick: () -> Unit) {
    val c = MaterialTheme.grove
    Text(
        label,
        fontFamily = PlexSans,
        fontWeight = FontWeight.SemiBold,
        fontSize = 12.sp,
        color = c.accent,
        modifier = Modifier
            .clip(RoundedCornerShape(9.dp))
            .background(c.surface2)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 7.dp),
    )
}
