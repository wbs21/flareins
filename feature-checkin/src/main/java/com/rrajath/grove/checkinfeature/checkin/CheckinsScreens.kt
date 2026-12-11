package com.rrajath.grove.checkinfeature.checkin

import android.app.DatePickerDialog
import android.content.Context
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.os.ConfigurationCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.rrajath.grove.checkinfeature.R
import com.rrajath.grove.coreui.ui.components.GroveDropdownMenu
import com.rrajath.grove.coreui.ui.components.GroveModalBottomSheet
import com.rrajath.grove.coreui.ui.theme.PlexMono
import com.rrajath.grove.coreui.ui.theme.PlexSans
import com.rrajath.grove.coreui.ui.theme.grove
import com.rrajath.grove.coreorg.vault.FileStore
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.flareins.record.CheckinProject

@Composable
fun CheckinsHomeScreen(
    store: FileStore,
    onOpenProject: (String) -> Unit,
) {
    val c = MaterialTheme.grove
    val viewModel: CheckinsViewModel = viewModel(
        key = "checkins",
        factory = CheckinsViewModel.factory(store),
    )
    val state by viewModel.state.collectAsStateWithLifecycle()
    var creating by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<CheckinProject?>(null) }
    var deleting by remember { mutableStateOf<CheckinProject?>(null) }

    LaunchedEffect(Unit) { viewModel.refresh() }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.refresh() }

    val active = state.projects.filterNot { it.archived }
    val archived = state.projects.filter { it.archived }

    Box(Modifier.fillMaxSize().navigationBarsPadding().background(c.bg)) {
        Column(Modifier.fillMaxSize()) {
            if (archived.isNotEmpty()) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.End,
                ) {
                    TextButton(onClick = viewModel::toggleArchived) {
                        Text(
                            stringResource(
                                if (state.showArchived) R.string.checkins_hide_archived
                                else R.string.checkins_show_archived,
                            ),
                            fontFamily = PlexSans,
                            fontSize = 12.sp,
                            color = c.accent,
                        )
                    }
                }
            }
            when {
                state.loading && state.projects.isEmpty() -> Box(
                    Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(color = c.accent, modifier = Modifier.size(24.dp))
                }
                state.projects.isEmpty() -> Text(
                    stringResource(R.string.checkins_empty),
                    fontFamily = PlexSans,
                    fontSize = 14.sp,
                    color = c.ink3,
                    modifier = Modifier
                        .padding(top = 80.dp, start = 16.dp, end = 16.dp)
                        .fillMaxWidth(),
                )
                else -> LazyColumn(
                    Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 96.dp),
                ) {
                    itemsIndexed(active, key = { _, project -> project.fileName }) { index, project ->
                        ProjectRow(
                            project = project,
                            canMoveUp = index > 0,
                            canMoveDown = index < active.lastIndex,
                            onOpen = { onOpenProject(project.fileName) },
                            onEdit = { editing = project },
                            onArchive = { viewModel.setArchived(project, true) },
                            onMove = { delta -> viewModel.move(project, delta) },
                            onDelete = { deleting = project },
                        )
                        Box(Modifier.fillMaxWidth().padding(start = 16.dp).height(1.dp).background(c.line))
                    }
                    if (state.showArchived && archived.isNotEmpty()) {
                        item(key = "archived-label") {
                            Text(
                                stringResource(R.string.checkins_archived),
                                fontFamily = PlexSans,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 12.sp,
                                color = c.ink3,
                                modifier = Modifier.padding(start = 16.dp, top = 20.dp, bottom = 6.dp),
                            )
                        }
                        items(archived, key = { it.fileName }) { project ->
                            ProjectRow(
                                project = project,
                                canMoveUp = false,
                                canMoveDown = false,
                                onOpen = { onOpenProject(project.fileName) },
                                onEdit = { editing = project },
                                onArchive = { viewModel.setArchived(project, false) },
                                onMove = {},
                                onDelete = { deleting = project },
                            )
                            Box(Modifier.fillMaxWidth().padding(start = 16.dp).height(1.dp).background(c.line))
                        }
                    }
                }
            }
        }
        FloatingActionButton(
            onClick = { creating = true },
            containerColor = c.accent,
            contentColor = c.accentInk,
            modifier = Modifier.align(Alignment.BottomEnd).padding(end = 18.dp, bottom = 24.dp),
        ) {
            Icon(
                Icons.Default.Add,
                contentDescription = stringResource(R.string.checkins_new_project),
            )
        }
    }

    if (creating) {
        CheckinProjectDialog(
            initial = null,
            onDismiss = { creating = false },
            onConfirm = { title, description ->
                creating = false
                viewModel.create(title, description)
            },
        )
    }
    editing?.let { project ->
        CheckinProjectDialog(
            initial = project,
            onDismiss = { editing = null },
            onConfirm = { title, description ->
                editing = null
                viewModel.update(project, title, description)
            },
        )
    }
    deleting?.let { project ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(stringResource(R.string.checkins_delete_project_title)) },
            text = {
                Text(
                    stringResource(R.string.checkins_delete_project_body, project.title),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    deleting = null
                    viewModel.delete(project)
                }) {
                    Text(stringResource(R.string.action_delete), color = c.red)
                }
            },
            dismissButton = {
                TextButton(onClick = { deleting = null }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ProjectRow(
    project: CheckinProject,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onOpen: () -> Unit,
    onEdit: () -> Unit,
    onArchive: () -> Unit,
    onMove: (Int) -> Unit,
    onDelete: () -> Unit,
) {
    val c = MaterialTheme.grove
    var menuOpen by remember { mutableStateOf(false) }
    Box {
        Row(
            Modifier
                .fillMaxWidth()
                .combinedClickable(onClick = onOpen, onLongClick = { menuOpen = true })
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    project.title,
                    fontFamily = PlexSans,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 16.sp,
                    color = c.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (project.description.isNotBlank()) {
                    Text(
                        project.description,
                        fontFamily = PlexSans,
                        fontSize = 12.5.sp,
                        color = c.ink2,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 3.dp),
                    )
                }
                if (project.archived) {
                    Text(
                        stringResource(R.string.checkins_archived),
                        fontFamily = PlexSans,
                        fontSize = 10.5.sp,
                        color = c.ink3,
                        modifier = Modifier.padding(top = 3.dp),
                    )
                }
            }
            Spacer(Modifier.width(12.dp))
            Box(
                Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(c.surface2)
                    .padding(horizontal = 10.dp, vertical = 5.dp),
            ) {
                Text(
                    project.totalCount.toString(),
                    fontFamily = PlexMono,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 13.sp,
                    color = c.accent,
                )
            }
        }
        GroveDropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.checkins_edit)) },
                onClick = { menuOpen = false; onEdit() },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.action_move_up)) },
                enabled = canMoveUp,
                onClick = { menuOpen = false; onMove(-1) },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.action_move_down)) },
                enabled = canMoveDown,
                onClick = { menuOpen = false; onMove(1) },
            )
            DropdownMenuItem(
                text = {
                    Text(
                        stringResource(
                            if (project.archived) R.string.checkins_unarchive
                            else R.string.checkins_archive,
                        ),
                    )
                },
                onClick = { menuOpen = false; onArchive() },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.action_delete)) },
                onClick = { menuOpen = false; onDelete() },
            )
        }
    }
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun CheckinProjectDialog(
    initial: CheckinProject?,
    onDismiss: () -> Unit,
    onConfirm: (String, String) -> Unit,
) {
    val c = MaterialTheme.grove
    var title by remember { mutableStateOf(initial?.title.orEmpty()) }
    var description by remember { mutableStateOf(initial?.description.orEmpty()) }
    GroveModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = c.bg,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .imePadding()
                .padding(horizontal = 22.dp)
                .padding(bottom = 30.dp),
        ) {
            Text(
                stringResource(
                    if (initial == null) R.string.checkins_new_project
                    else R.string.checkins_edit_project,
                ),
                style = MaterialTheme.typography.titleLarge,
                color = c.ink,
                modifier = Modifier.padding(top = 2.dp, bottom = 14.dp),
            )
            OutlinedTextField(
                value = title,
                onValueChange = { title = it },
                singleLine = true,
                label = { Text(stringResource(R.string.checkins_name)) },
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = description,
                onValueChange = { description = it },
                singleLine = true,
                label = { Text(stringResource(R.string.checkins_note)) },
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(18.dp))
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.action_cancel), color = c.ink2)
                }
                TextButton(
                    enabled = title.isNotBlank(),
                    onClick = { onConfirm(title, description) },
                ) {
                    Text(
                        stringResource(
                            if (initial == null) R.string.action_create else R.string.action_save,
                        ),
                        color = c.accent,
                    )
                }
            }
        }
    }
}

@Composable
fun CheckinDetailScreen(
    store: FileStore,
    fileName: String,
) {
    val c = MaterialTheme.grove
    val context = androidx.compose.ui.platform.LocalContext.current
    val repository = remember(store) { CheckinRepository(store) }
    val scope = rememberCoroutineScope()
    var project by remember(fileName) { mutableStateOf<CheckinProject?>(null) }
    var loading by remember(fileName) { mutableStateOf(true) }
    var month by remember(fileName) { mutableStateOf(YearMonth.now()) }
    var selectedDate by remember(fileName) { mutableStateOf(LocalDate.now()) }
    var deleteTarget by remember { mutableStateOf<LocalDate?>(null) }
    val today = LocalDate.now()

    suspend fun reload() {
        project = withContext(Dispatchers.IO) {
            runCatching { repository.get(fileName) }.getOrNull()
        }
        loading = false
    }

    LaunchedEffect(fileName) { reload() }

    if (loading) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(color = c.accent, modifier = Modifier.size(24.dp))
        }
        return
    }
    val current = project
    if (current == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(stringResource(R.string.checkins_empty), color = c.ink3)
        }
        return
    }

    val counts = remember(current.dates) { current.countsByDay() }
    val locale = ConfigurationCompat.getLocales(LocalConfiguration.current)[0]
    val weekdays = remember(locale) {
        DayOfWeek.entries.map { it.getDisplayName(TextStyle.SHORT, locale) }
    }
    val cells = remember(month) {
        buildList {
            repeat(month.atDay(1).dayOfWeek.value - 1) { add(null) }
            for (day in 1..month.lengthOfMonth()) add(month.atDay(day))
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .navigationBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Text(
            current.title,
            fontFamily = PlexSans,
            fontWeight = FontWeight.SemiBold,
            fontSize = 20.sp,
            color = c.ink,
        )
        if (current.description.isNotBlank()) {
            Text(
                current.description,
                fontFamily = PlexSans,
                fontSize = 13.sp,
                color = c.ink2,
                modifier = Modifier.padding(top = 3.dp),
            )
        }
        Text(
            stringResource(R.string.checkins_total_count, current.totalCount),
            fontFamily = PlexMono,
            fontSize = 12.sp,
            color = c.ink3,
            modifier = Modifier.padding(top = 6.dp),
        )

        Row(
            Modifier.fillMaxWidth().padding(top = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = { month = month.minusMonths(1) }) { Text("‹", fontSize = 22.sp) }
            Text(
                month.toString(),
                fontFamily = PlexMono,
                fontSize = 14.sp,
                color = c.ink,
                modifier = Modifier.weight(1f),
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )
            TextButton(
                enabled = month.isBefore(YearMonth.now()),
                onClick = { month = month.plusMonths(1) },
            ) { Text("›", fontSize = 22.sp) }
        }

        Row(Modifier.fillMaxWidth()) {
            weekdays.forEach { label ->
                Text(
                    label,
                    fontFamily = PlexSans,
                    fontSize = 10.sp,
                    color = c.ink3,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    modifier = Modifier.weight(1f),
                )
            }
        }
        cells.chunked(7).forEach { week ->
            Row(Modifier.fillMaxWidth().padding(top = 3.dp)) {
                week.forEach { date ->
                    Box(Modifier.weight(1f).height(44.dp).padding(2.dp)) {
                        if (date != null) {
                            val count = counts[date] ?: 0
                            val future = date.isAfter(today)
                            Box(
                                Modifier
                                    .fillMaxSize()
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (count > 0) c.accentSoft else Color.Transparent)
                                    .clickable(enabled = !future) {
                                        if (count > 0) {
                                            deleteTarget = date
                                        } else {
                                            scope.launch {
                                                withContext(Dispatchers.IO) {
                                                    runCatching {
                                                        repository.addCheckin(fileName, date)
                                                    }
                                                }
                                                reload()
                                            }
                                        }
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text(
                                        date.dayOfMonth.toString(),
                                        fontFamily = PlexSans,
                                        fontSize = 12.sp,
                                        color = if (future) c.ink3 else c.ink,
                                    )
                                    if (count > 0) {
                                        Text(
                                            "×$count",
                                            fontFamily = PlexMono,
                                            fontSize = 8.5.sp,
                                            color = c.accent,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                repeat(7 - week.size) { Spacer(Modifier.weight(1f)) }
            }
        }

        Row(
            Modifier.fillMaxWidth().padding(top = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedButton(
                onClick = {
                    showDatePicker(context, selectedDate) { selectedDate = it }
                },
            ) {
                Text(
                    selectedDate.format(DateTimeFormatter.ofPattern("yyyy-MM-dd")),
                    fontFamily = PlexMono,
                    fontSize = 12.sp,
                )
            }
            Spacer(Modifier.weight(1f))
            Button(
                enabled = !selectedDate.isAfter(today),
                onClick = {
                    scope.launch {
                        withContext(Dispatchers.IO) {
                            runCatching { repository.addCheckin(fileName, selectedDate) }
                        }
                        reload()
                    }
                },
            ) {
                Text(stringResource(R.string.checkins_add))
            }
        }
        Spacer(Modifier.height(24.dp))
    }

    deleteTarget?.let { date ->
        val count = counts[date] ?: 0
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text(stringResource(R.string.checkins_delete_checkin_title)) },
            text = { Text(date.format(DateTimeFormatter.ofPattern("yyyy-MM-dd"))) },
            confirmButton = {
                Row {
                    TextButton(onClick = {
                        deleteTarget = null
                        scope.launch {
                            withContext(Dispatchers.IO) {
                                runCatching { repository.removeCheckin(fileName, date, 1) }
                            }
                            reload()
                        }
                    }) {
                        Text(stringResource(R.string.checkins_delete_once))
                    }
                    if (count > 1) {
                        TextButton(onClick = {
                            deleteTarget = null
                            scope.launch {
                                withContext(Dispatchers.IO) {
                                    runCatching { repository.removeCheckin(fileName, date, count) }
                                }
                                reload()
                            }
                        }) {
                            Text(stringResource(R.string.checkins_delete_all, count))
                        }
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }
}

private fun showDatePicker(context: Context, initial: LocalDate, onPick: (LocalDate) -> Unit) {
    val dialog = DatePickerDialog(
        context,
        { _, year, month, day -> onPick(LocalDate.of(year, month + 1, day)) },
        initial.year,
        initial.monthValue - 1,
        initial.dayOfMonth,
    )
    dialog.datePicker.maxDate = System.currentTimeMillis()
    dialog.show()
}
