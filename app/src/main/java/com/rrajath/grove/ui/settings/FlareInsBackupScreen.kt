package com.rrajath.grove.ui.settings

import android.provider.DocumentsContract
import android.net.Uri
import android.text.format.DateUtils
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.rrajath.grove.GroveApplication
import com.rrajath.grove.coremodel.settings.GroveSettings
import com.rrajath.grove.R
import com.rrajath.grove.coreui.ui.components.Pill
import com.rrajath.grove.coreui.ui.components.DropdownPicker
import com.rrajath.grove.coreui.ui.screens.IconGlyph
import com.rrajath.grove.ui.screens.settings.RowDivider
import com.rrajath.grove.ui.screens.settings.SectionLabel
import com.rrajath.grove.ui.screens.settings.SettingsGroup
import com.rrajath.grove.ui.screens.settings.SettingsRow
import com.rrajath.grove.ui.screens.settings.ToggleRow
import com.rrajath.grove.coreui.ui.theme.PlexMono
import com.rrajath.grove.coreui.ui.theme.PlexSans
import com.rrajath.grove.coreui.ui.theme.grove
import com.rrajath.grove.coreui.ui.util.backArrowGlyph
import com.rrajath.grove.settings.backup.BackupPoint
import com.rrajath.grove.settings.backup.BackupPointHealth
import com.rrajath.grove.settings.backup.BackupPointKind
import com.rrajath.grove.settings.backup.RestorePlan
import com.rrajath.grove.settings.backup.VaultRestoreService
import com.rrajath.grove.vault.VaultBackup
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.text.DateFormat
import java.util.Date

/**
 * Local tasks backup/restore plus an optional full zip. Notes already have LAN
 * sync, so tasks are the data that needs a real local safety net.
 */
@Composable
fun FlareInsBackupScreen(onBack: () -> Unit) {
    val c = MaterialTheme.grove
    val context = LocalContext.current
    val resources = LocalResources.current
    val app = context.applicationContext as GroveApplication
    var working by remember { mutableStateOf(false) }
    var pendingRestore by remember { mutableStateOf<Uri?>(null) }
    var pendingNotesRestore by remember { mutableStateOf<Uri?>(null) }
    var pendingAutoRestore by remember { mutableStateOf<RestorePlan?>(null) }
    var restorePoints by remember { mutableStateOf<List<BackupPoint>>(emptyList()) }
    var restorePointsError by remember { mutableStateOf(false) }
    var restorePointsReload by remember { mutableIntStateOf(0) }
    var pointHealth by remember { mutableStateOf<Map<String, BackupPointHealth>>(emptyMap()) }
    var selectedRestoreIndex by remember { mutableIntStateOf(0) }
    var restoreDetail by remember { mutableStateOf<VaultBackup.NotesRestoreResult?>(null) }
    var conflictBatch by remember { mutableStateOf(VaultBackup.lastConflictBatch(context)) }
    val settings by app.settingsRepository.settings.collectAsStateWithLifecycle(initialValue = GroveSettings())
    val scope = rememberCoroutineScope()
    var pendingAutoBackupEnable by remember { mutableStateOf(false) }

    LaunchedEffect(settings.autoBackupTreeUri, settings.autoBackupLastSuccessAt, restorePointsReload) {
        val tree = settings.autoBackupTreeUri
        if (tree.isNullOrBlank()) {
            restorePoints = emptyList()
            restorePointsError = false
        } else {
            val loaded = withContext(Dispatchers.IO) {
                runCatching { app.backupCatalog.points(tree) }
            }
            restorePoints = loaded.getOrDefault(emptyList())
            restorePointsError = loaded.isFailure
        }
        selectedRestoreIndex = 0
        pointHealth = emptyMap()
    }

    LaunchedEffect(restorePoints, settings.autoBackupTreeUri) {
        val tree = settings.autoBackupTreeUri
        pointHealth = if (tree.isNullOrBlank() || restorePoints.isEmpty()) {
            emptyMap()
        } else {
            withContext(Dispatchers.IO) {
                runCatching { app.backupCatalog.health(tree, restorePoints) }
                    .getOrDefault(emptyMap())
            }
        }
    }

    val autoBackupFolderPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree(),
    ) { uri ->
        if (uri == null) {
            pendingAutoBackupEnable = false
            return@rememberLauncherForActivityResult
        }
        val persisted = runCatching {
            context.contentResolver.takePersistableUriPermission(
                uri,
                android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
        }.isSuccess
        if (!persisted) {
            pendingAutoBackupEnable = false
            Toast.makeText(context, R.string.settings_vault_failed, Toast.LENGTH_LONG).show()
            return@rememberLauncherForActivityResult
        }
        scope.launch {
            app.settingsRepository.setAutoBackupTreeUri(uri.toString())
            val enableNow = pendingAutoBackupEnable
            if (enableNow) {
                pendingAutoBackupEnable = false
                app.settingsRepository.setAutoBackupEnabled(true)
            }
            if (enableNow || settings.autoBackupEnabled) {
                app.autoBackupManager.flush(force = true)
                Toast.makeText(context, R.string.settings_backup_auto_saved, Toast.LENGTH_SHORT).show()
            }
        }
    }

    val autoBackupFolderLabel = settings.autoBackupTreeUri?.let { raw ->
        runCatching {
            DocumentsContract.getTreeDocumentId(Uri.parse(raw)).substringAfterLast(':')
        }.getOrNull()?.ifBlank { null }
            ?: Uri.parse(raw).lastPathSegment
            ?: raw
    } ?: stringResource(R.string.settings_backup_auto_folder_none)
    val autoBackupIntervals = listOf(1, 3, 7, 14, 28)
    val autoBackupIntervalLabels = listOf(
        stringResource(R.string.settings_backup_auto_day_1),
        stringResource(R.string.settings_backup_auto_day_3),
        stringResource(R.string.settings_backup_auto_week_1),
        stringResource(R.string.settings_backup_auto_week_2),
        stringResource(R.string.settings_backup_auto_week_4),
    )
    val selectedAutoBackupInterval = autoBackupIntervals.indexOf(settings.autoBackupIntervalDays)
        .takeIf { it >= 0 } ?: 0
    val autoBackupFullIntervals = listOf(10, 20, 30, 60, 90)
    val autoBackupFullIntervalLabels = autoBackupFullIntervals.map { days ->
        resources.getString(R.string.settings_backup_auto_days, days)
    }
    val selectedFullInterval = autoBackupFullIntervals.indexOf(settings.autoBackupFullIntervalDays)
        .takeIf { it >= 0 } ?: 2
    val fullRetentionCounts = (1..100).toList()
    val fullRetentionLabels = fullRetentionCounts.map { count ->
        resources.getString(R.string.settings_backup_auto_retention_item, count)
    }
    val selectedFullRetention = settings.autoBackupFullRetentionCount.coerceIn(1, 100) - 1
    val autoBackupRetentionCounts = (1..100).toList()
    val autoBackupRetentionLabels = autoBackupRetentionCounts.map { count ->
        resources.getString(R.string.settings_backup_auto_retention_item, count)
    }
    val selectedAutoBackupRetention = settings.autoBackupRetentionCount.coerceIn(1, 100) - 1

    suspend fun currentTasks() = withTimeoutOrNull(5_000) { app.fileStore.filterNotNull().first() }

    suspend fun currentCheckins() = withTimeoutOrNull(5_000) { app.checkinsStore.filterNotNull().first() }

    suspend fun currentAccount() = withTimeoutOrNull(5_000) { app.accountStore.filterNotNull().first() }

    val restoreService = remember(app, context) {
        VaultRestoreService(
            tasks = { currentTasks() },
            checkins = { currentCheckins() },
            account = { currentAccount() },
            notes = { app.notesEngine },
            notesDir = { app.notesDirRelative },
            safetyDirectory = File(context.filesDir, "flareins/backups"),
            vaultGate = app.vaultGate,
        )
    }

    val pickRestore = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) pendingRestore = uri
    }

    val pickNotesRestore = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) pendingNotesRestore = uri
    }

    fun restoreNotes(uri: Uri) {
        app.appScope.launch(Dispatchers.Main) {
            working = true
            val result = runCatching {
                restoreService.restoreNotes(context, uri)
            }
            working = false
            result.onSuccess {
                // Notes sync is LAN-based, not the notebook sync manager.
                app.appScope.launch { runCatching { app.notesSync.resumeLastSession() } }
                if (it.skippedPaths.isNotEmpty()) {
                    restoreDetail = it
                } else {
                    Toast.makeText(
                        context,
                        resources.getString(
                            R.string.settings_backup_notes_restored,
                            it.added,
                            it.copied,
                        ),
                        Toast.LENGTH_LONG,
                    ).show()
                }
            }.onFailure {
                Toast.makeText(
                    context,
                    R.string.settings_backup_restore_failed,
                    Toast.LENGTH_LONG,
                ).show()
            }
        }
    }

    fun restore(uri: Uri) {
        app.appScope.launch(Dispatchers.Main) {
            working = true
            val result = runCatching {
                restoreService.restoreManual(context, uri)
            }
            working = false
            result.onSuccess {
                conflictBatch = VaultBackup.lastConflictBatch(context)
                app.syncManager.requestSync("tasks restored")
                Toast.makeText(
                    context,
                    if (it.conflicts > 0) {
                        resources.getString(
                            R.string.settings_backup_merged_conflicts,
                            it.tasks,
                            it.checkins,
                            it.account,
                            it.conflicts,
                        )
                    } else {
                        resources.getString(
                            R.string.settings_backup_restored,
                            it.tasks,
                            it.checkins,
                            it.account,
                        )
                    },
                    Toast.LENGTH_LONG,
                ).show()
            }.onFailure {
                Toast.makeText(context, R.string.settings_backup_restore_failed, Toast.LENGTH_LONG).show()
            }
        }
    }

    fun restorePlan(plan: RestorePlan) {
        app.appScope.launch(Dispatchers.Main) {
            working = true
            val result = withContext(Dispatchers.IO) {
                runCatching { restoreService.restorePlan(plan) }
            }
            working = false
            result.onSuccess { restored ->
                conflictBatch = VaultBackup.lastConflictBatch(context)
                app.syncManager.requestSync("automatic backup restored")
                val message = if (restored.conflicts > 0) {
                    resources.getString(
                        R.string.settings_backup_merged_conflicts,
                        restored.tasks,
                        restored.checkins,
                        restored.account,
                        restored.conflicts,
                    )
                } else {
                    resources.getString(
                        R.string.settings_backup_restored,
                        restored.tasks,
                        restored.checkins,
                        restored.account,
                    )
                }
                Toast.makeText(context, message, Toast.LENGTH_LONG).show()
            }.onFailure {
                Toast.makeText(context, R.string.settings_backup_restore_failed, Toast.LENGTH_LONG).show()
            }
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(c.bg)
            .navigationBarsPadding(),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = 14.dp, end = 14.dp, top = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(R.string.settings_backup_title),
                style = MaterialTheme.typography.titleLarge,
                color = c.ink,
                modifier = Modifier.weight(1f),
            )
            if (working) {
                CircularProgressIndicator(
                    color = c.accent,
                    strokeWidth = 2.dp,
                    modifier = Modifier.size(20.dp),
                )
            }
        }

        Column(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 14.dp),
        ) {
            SectionLabel(stringResource(R.string.settings_backup_auto_section))
            SettingsGroup {
                ToggleRow(
                    label = stringResource(R.string.settings_backup_auto_toggle),
                    description = stringResource(R.string.settings_backup_auto_toggle_desc),
                    checked = settings.autoBackupEnabled,
                    onToggle = { enabled ->
                        if (enabled && settings.autoBackupTreeUri == null) {
                            pendingAutoBackupEnable = true
                            autoBackupFolderPicker.launch(null)
                        } else {
                            scope.launch {
                                app.settingsRepository.setAutoBackupEnabled(enabled)
                                if (enabled) app.autoBackupManager.flush(force = true)
                            }
                        }
                    },
                )
                if (settings.autoBackupEnabled) {
                    RowDivider()
                    SettingsRow(
                        label = stringResource(R.string.settings_backup_auto_folder),
                        description = autoBackupFolderLabel,
                        onClick = {
                            pendingAutoBackupEnable = false
                            autoBackupFolderPicker.launch(null)
                        },
                        trailing = {
                            Text(
                                stringResource(R.string.settings_backup_auto_choose),
                                color = c.accent,
                                fontFamily = PlexSans,
                                fontSize = 13.sp,
                                modifier = Modifier.padding(end = 4.dp),
                            )
                        },
                    )
                    RowDivider()
                    Column(Modifier.padding(horizontal = 15.dp, vertical = 12.dp)) {
                        Text(
                            stringResource(R.string.settings_backup_auto_interval),
                            fontFamily = PlexSans,
                            fontWeight = FontWeight.Medium,
                            fontSize = 14.5.sp,
                            color = c.ink,
                        )
                        Text(
                            stringResource(R.string.settings_backup_auto_interval_desc),
                            fontFamily = PlexSans,
                            fontSize = 12.sp,
                            color = c.ink2,
                            modifier = Modifier.padding(top = 2.dp),
                        )
                        DropdownPicker(
                            options = autoBackupIntervalLabels,
                            selectedIndex = selectedAutoBackupInterval,
                            onSelect = { index ->
                                scope.launch {
                                    app.settingsRepository.setAutoBackupIntervalDays(autoBackupIntervals[index])
                                }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 10.dp),
                        )
                    }
                    RowDivider()
                    Column(Modifier.padding(horizontal = 15.dp, vertical = 12.dp)) {
                        Text(
                            stringResource(R.string.settings_backup_auto_full_interval),
                            fontFamily = PlexSans,
                            fontWeight = FontWeight.Medium,
                            fontSize = 14.5.sp,
                            color = c.ink,
                        )
                        Text(
                            stringResource(R.string.settings_backup_auto_full_interval_desc),
                            fontFamily = PlexSans,
                            fontSize = 12.sp,
                            color = c.ink2,
                            modifier = Modifier.padding(top = 2.dp),
                        )
                        DropdownPicker(
                            options = autoBackupFullIntervalLabels,
                            selectedIndex = selectedFullInterval,
                            onSelect = { index ->
                                scope.launch {
                                    app.settingsRepository.setAutoBackupFullIntervalDays(
                                        autoBackupFullIntervals[index],
                                    )
                                }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 10.dp),
                        )
                    }
                    RowDivider()
                    Column(Modifier.padding(horizontal = 15.dp, vertical = 12.dp)) {
                        Text(
                            stringResource(R.string.settings_backup_auto_retention),
                            fontFamily = PlexSans,
                            fontWeight = FontWeight.Medium,
                            fontSize = 14.5.sp,
                            color = c.ink,
                        )
                        Text(
                            stringResource(R.string.settings_backup_auto_retention_desc),
                            fontFamily = PlexSans,
                            fontSize = 12.sp,
                            color = c.ink2,
                            modifier = Modifier.padding(top = 2.dp),
                        )
                        DropdownPicker(
                            options = autoBackupRetentionLabels,
                            selectedIndex = selectedAutoBackupRetention,
                            onSelect = { index ->
                                scope.launch {
                                    app.settingsRepository.setAutoBackupRetentionCount(
                                        autoBackupRetentionCounts[index],
                                    )
                                }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 10.dp),
                        )
                    }
                    RowDivider()
                    Column(Modifier.padding(horizontal = 15.dp, vertical = 12.dp)) {
                        Text(
                            stringResource(R.string.settings_backup_auto_full_retention),
                            fontFamily = PlexSans,
                            fontWeight = FontWeight.Medium,
                            fontSize = 14.5.sp,
                            color = c.ink,
                        )
                        Text(
                            stringResource(R.string.settings_backup_auto_full_retention_desc),
                            fontFamily = PlexSans,
                            fontSize = 12.sp,
                            color = c.ink2,
                            modifier = Modifier.padding(top = 2.dp),
                        )
                        DropdownPicker(
                            options = fullRetentionLabels,
                            selectedIndex = selectedFullRetention,
                            onSelect = { index ->
                                scope.launch {
                                    app.settingsRepository.setAutoBackupFullRetentionCount(
                                        fullRetentionCounts[index],
                                    )
                                }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 10.dp),
                        )
                    }
                    RowDivider()
                    val last = settings.autoBackupLastSuccessAt
                    SettingsRow(
                        label = stringResource(R.string.settings_backup_auto_last),
                        description = last?.let {
                            DateUtils.getRelativeTimeSpanString(
                                it,
                                System.currentTimeMillis(),
                                DateUtils.MINUTE_IN_MILLIS,
                            ).toString()
                        } ?: stringResource(R.string.settings_backup_auto_never),
                        trailing = {
                            if (last != null) {
                                Pill(stringResource(R.string.settings_backup_done), c.green, c.greenSoft)
                            }
                        },
                    )
                    if (settings.autoBackupLastError) {
                        RowDivider()
                        SettingsRow(
                            label = stringResource(R.string.settings_backup_auto_error),
                            description = settings.autoBackupLastErrorMessage
                                ?.takeIf { it.isNotBlank() }
                                ?: stringResource(R.string.settings_backup_auto_error_desc),
                            trailing = {},
                        )
                    }
                    if (settings.autoBackupTreeUri != null) {
                        RowDivider()
                        SettingsRow(
                            label = stringResource(R.string.settings_backup_auto_now),
                            description = stringResource(R.string.settings_backup_auto_now_desc),
                            trailing = {
                                TextButton(
                                    enabled = !working,
                                    onClick = {
                                        working = true
                                        scope.launch {
                                            app.autoBackupManager.flush(force = true)
                                            working = false
                                        }
                                    },
                                ) {
                                    Text(
                                        stringResource(R.string.settings_backup_auto_now_action),
                                        color = c.accent,
                                    )
                                }
                            },
                        )
                    }
                }
            }

            SectionLabel(stringResource(R.string.settings_backup_restore_point))
            SettingsGroup {
                if (restorePoints.isEmpty()) {
                    SettingsRow(
                        label = stringResource(
                            if (restorePointsError) {
                                R.string.settings_backup_restore_point_unreadable
                            } else {
                                R.string.settings_backup_restore_point_none
                            },
                        ),
                        description = stringResource(
                            if (restorePointsError) {
                                R.string.settings_backup_restore_point_unreadable_desc
                            } else {
                                R.string.settings_backup_restore_point_none_desc
                            },
                        ),
                        trailing = {
                            if (restorePointsError) {
                                TextButton(onClick = { restorePointsReload++ }) {
                                    Text(
                                        stringResource(R.string.settings_backup_restore_point_retry),
                                        color = c.accent,
                                    )
                                }
                            }
                        },
                    )
                } else {
                    Column(Modifier.padding(horizontal = 15.dp, vertical = 12.dp)) {
                        Text(
                            stringResource(
                                R.string.settings_backup_restore_point_summary,
                                restorePoints.count { it.kind == BackupPointKind.FULL },
                                restorePoints.count { it.kind == BackupPointKind.INCREMENTAL },
                            ),
                            fontFamily = PlexMono,
                            fontSize = 11.sp,
                            color = c.ink3,
                            modifier = Modifier.padding(bottom = 8.dp),
                        )
                        val labels = restorePoints.map { point ->
                            val kind = resources.getString(
                                if (point.kind == BackupPointKind.FULL) {
                                    R.string.settings_backup_restore_point_full
                                } else {
                                    R.string.settings_backup_restore_point_incremental
                                },
                            )
                            val time = DateUtils.getRelativeTimeSpanString(
                                point.createdAt,
                                System.currentTimeMillis(),
                                DateUtils.MINUTE_IN_MILLIS,
                            ).toString()
                            val absolute = DateFormat.getDateTimeInstance(
                                DateFormat.SHORT,
                                DateFormat.SHORT,
                            ).format(Date(point.createdAt))
                            val health = when (pointHealth[point.id]) {
                                BackupPointHealth.MISSING ->
                                    " · ${resources.getString(R.string.settings_backup_restore_point_missing)}"
                                BackupPointHealth.AVAILABLE ->
                                    " · ${resources.getString(R.string.settings_backup_restore_point_available)}"
                                else -> ""
                            }
                            "$kind · $absolute · $time$health"
                        }
                        DropdownPicker(
                            options = labels,
                            selectedIndex = selectedRestoreIndex.coerceIn(0, labels.lastIndex),
                            onSelect = { selectedRestoreIndex = it },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        TextButton(
                            enabled = !working,
                            onClick = {
                                val point = restorePoints.getOrNull(selectedRestoreIndex) ?: return@TextButton
                                val tree = settings.autoBackupTreeUri ?: return@TextButton
                                scope.launch {
                                    val plan = withContext(Dispatchers.IO) {
                                        app.backupCatalog.prepare(
                                            tree,
                                            point,
                                            File(context.cacheDir, "flareins-restore"),
                                        )
                                    }
                                    if (plan.complete) {
                                        pendingAutoRestore = plan
                                    } else {
                                        plan.archive.delete()
                                        Toast.makeText(
                                            context,
                                            R.string.settings_backup_restore_failed,
                                            Toast.LENGTH_LONG,
                                        ).show()
                                    }
                                }
                            },
                        ) {
                            Text(
                                stringResource(R.string.settings_backup_restore_point_action),
                                color = c.accent,
                            )
                        }
                    }
                }
            }

            SectionLabel(stringResource(R.string.settings_backup_restore_section))
            SettingsGroup {
                SettingsRow(
                    label = stringResource(R.string.settings_backup_tasks_restore),
                    description = stringResource(R.string.settings_backup_tasks_restore_desc),
                    onClick = if (working) null else ({ pickRestore.launch(arrayOf("application/zip", "application/octet-stream", "*/*")) }),
                    trailing = {
                        TextButton(
                            onClick = { pickRestore.launch(arrayOf("application/zip", "application/octet-stream", "*/*")) },
                            enabled = !working,
                        ) {
                            Text(stringResource(R.string.settings_backup_restore_action), color = c.accent)
                        }
                    },
                )
                RowDivider()
                SettingsRow(
                    label = stringResource(R.string.settings_backup_notes_restore),
                    description = stringResource(R.string.settings_backup_notes_restore_desc),
                    onClick = if (working) null else ({
                        pickNotesRestore.launch(
                            arrayOf("application/zip", "application/octet-stream", "*/*"),
                        )
                    }),
                    trailing = {
                        TextButton(
                            onClick = {
                                pickNotesRestore.launch(
                                    arrayOf("application/zip", "application/octet-stream", "*/*"),
                                )
                            },
                            enabled = !working,
                        ) {
                            Text(stringResource(R.string.settings_backup_restore_action), color = c.accent)
                        }
                    },
                )
            }
            if (conflictBatch != null) {
                SectionLabel(stringResource(R.string.settings_backup_conflicts_section))
                SettingsGroup {
                    SettingsRow(
                        label = stringResource(R.string.settings_backup_conflicts_restore),
                        description = stringResource(
                            R.string.settings_backup_conflicts_desc,
                            VaultBackup.conflictCount(conflictBatch),
                        ),
                        onClick = if (working) null else ({
                            app.appScope.launch(Dispatchers.Main) {
                                working = true
                                val tasks = currentTasks()
                                val restored = runCatching {
                                    if (tasks != null) {
                                        VaultBackup.restoreConflicts(context, tasks)
                                    } else {
                                        0
                                    }
                                }
                                working = false
                                conflictBatch = VaultBackup.lastConflictBatch(context)
                                restored.onSuccess { count ->
                                    if (count > 0) {
                                        app.syncManager.requestSync("restore conflicts")
                                        Toast.makeText(
                                            context,
                                            resources.getString(R.string.settings_backup_conflicts_restored, count),
                                            Toast.LENGTH_LONG,
                                        ).show()
                                    }
                                }.onFailure {
                                    Toast.makeText(
                                        context,
                                        R.string.settings_backup_restore_failed,
                                        Toast.LENGTH_LONG,
                                    ).show()
                                }
                            }
                        }),
                        trailing = {
                            TextButton(
                                onClick = {
                                    if (conflictBatch != null) {
                                        VaultBackup.discardConflicts(context)
                                        conflictBatch = VaultBackup.lastConflictBatch(context)
                                    }
                                },
                                enabled = !working,
                            ) {
                                Text(
                                    stringResource(R.string.settings_backup_conflicts_discard),
                                    color = c.ink2,
                                )
                            }
                        },
                    )
                }
            }

            Text(
                stringResource(R.string.settings_backup_note),
                fontFamily = PlexMono,
                fontSize = 11.sp,
                color = c.ink3,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 14.dp),
            )
        }
    }

    restoreDetail?.let { detail ->
        AlertDialog(
            onDismissRequest = { restoreDetail = null },
            title = { Text(stringResource(R.string.settings_backup_notes_skipped_title)) },
            text = {
                Column {
                    Text(
                        stringResource(
                            R.string.settings_backup_notes_skipped_summary,
                            detail.added,
                            detail.copied,
                            detail.unchanged,
                            detail.skipped,
                        ),
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(
                        detail.skippedPaths.joinToString("\n"),
                        fontFamily = PlexMono,
                        fontSize = 11.sp,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { restoreDetail = null }) {
                    Text(stringResource(R.string.action_ok))
                }
            },
        )
    }

    if (pendingNotesRestore != null) {
        AlertDialog(
            onDismissRequest = { if (!working) pendingNotesRestore = null },
            title = { Text(stringResource(R.string.settings_backup_notes_restore_confirm_title)) },
            text = { Text(stringResource(R.string.settings_backup_notes_restore_confirm_message)) },
            confirmButton = {
                TextButton(
                    enabled = !working,
                    onClick = {
                        val uri = pendingNotesRestore ?: return@TextButton
                        pendingNotesRestore = null
                        restoreNotes(uri)
                    },
                ) {
                    Text(stringResource(R.string.settings_backup_restore_action))
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingNotesRestore = null }) {
                    Text(stringResource(R.string.settings_backup_cancel))
                }
            },
        )
    }

    pendingAutoRestore?.let { plan ->
        AlertDialog(
            onDismissRequest = {
                if (!working) {
                    plan.archive.delete()
                    pendingAutoRestore = null
                }
            },
            title = { Text(stringResource(R.string.settings_backup_restore_point_confirm_title)) },
            text = {
                Column {
                    Text(stringResource(R.string.settings_backup_restore_point_confirm_message))
                    Text(
                        stringResource(
                            R.string.settings_backup_restore_point_counts,
                            plan.tasks,
                            plan.checkins,
                            plan.account,
                            plan.notes,
                        ),
                        fontFamily = PlexMono,
                        fontSize = 11.sp,
                        color = c.ink3,
                        modifier = Modifier.padding(top = 10.dp),
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !working,
                    onClick = {
                        pendingAutoRestore = null
                        restorePlan(plan)
                    },
                ) {
                    Text(stringResource(R.string.settings_backup_restore_action))
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    plan.archive.delete()
                    pendingAutoRestore = null
                }) {
                    Text(stringResource(R.string.settings_backup_cancel))
                }
            },
        )
    }

    if (pendingRestore != null) {
        AlertDialog(
            onDismissRequest = { if (!working) pendingRestore = null },
            title = { Text(stringResource(R.string.settings_backup_restore_confirm_title)) },
            text = { Text(stringResource(R.string.settings_backup_restore_confirm_message)) },
            confirmButton = {
                TextButton(
                    enabled = !working,
                    onClick = {
                        val uri = pendingRestore ?: return@TextButton
                        pendingRestore = null
                        restore(uri)
                    },
                ) {
                    Text(stringResource(R.string.settings_backup_restore_action))
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingRestore = null }) {
                    Text(stringResource(R.string.settings_backup_cancel))
                }
            },
        )
    }
}
