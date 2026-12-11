package com.rrajath.grove.ui.settings

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.flareins.app.data.NotesSyncSettings
import com.flareins.app.data.RecoveryManager
import com.flareins.app.lan.ConflictChoice
import com.flareins.app.lan.ConflictType
import com.flareins.app.lan.LanDiscovery
import com.flareins.app.lan.LanError
import com.flareins.app.lan.LanService
import com.flareins.app.lan.SyncConflictRecord
import java.text.DateFormat
import java.util.Date
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import com.rrajath.grove.R
import com.rrajath.grove.orgeditorui.R as EditorUiR
import com.rrajath.grove.notes.NotesSyncScheduler
import com.rrajath.grove.ui.notes.CompactCaptureActivity
import com.rrajath.grove.coreui.ui.components.Pill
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
import kotlinx.coroutines.launch

/**
 * Notes-only LAN sync. The screen is a thin FlareIns-styled shell over
 * [LanService]; the service itself is rooted at `notes/` and has no path to
 * the task vault.
 */
@Composable
fun NotesSyncSettingsScreen(
    service: LanService,
    settings: NotesSyncSettings,
    conflicts: RecoveryManager,
    onBack: () -> Unit,
) {
    val c = MaterialTheme.grove
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val status by service.status.collectAsStateWithLifecycle()
    val connected by service.connected.collectAsStateWithLifecycle()
    val conflictRecords by service.conflicts.collectAsStateWithLifecycle()
    val summary by service.lastSummary.collectAsStateWithLifecycle()
    val firstSync by service.firstSyncPreview.collectAsStateWithLifecycle()

    var busy by remember { mutableStateOf(false) }
    var autoConnect by remember { mutableStateOf(settings.autoConnectEnabled) }
    var background by remember { mutableStateOf(settings.lanBackgroundSyncEnabled) }
    var attachments by remember { mutableStateOf(settings.syncAttachmentsEnabled) }
    var history by remember { mutableStateOf(settings.historySyncEnabled) }
    var batchChoice by remember { mutableStateOf<ConflictChoice?>(null) }
    var previewRecord by remember { mutableStateOf<SyncConflictRecord?>(null) }
    var previewSides by remember { mutableStateOf<RecoveryManager.ConflictSides?>(null) }
    var diagnostics by remember { mutableStateOf<String?>(null) }
    val scanPrompt = stringResource(R.string.note_sync_scan_prompt)
    val scanOptions = remember(scanPrompt) {
        ScanOptions().apply {
            setDesiredBarcodeFormats(ScanOptions.QR_CODE)
            setPrompt(scanPrompt)
            setBeepEnabled(false)
            setOrientationLocked(false)
            setCaptureActivity(CompactCaptureActivity::class.java)
        }
    }

    val scanLauncher = rememberLauncherForActivityResult(ScanContract()) { result ->
        PairingTrace.scanned(result.contents)
        val payload = result.contents?.let(::parseQrPairPayload)
        if (payload == null) {
            if (result.contents != null) {
                PairingTrace.invalid()
                Toast.makeText(context, R.string.note_sync_scan_invalid, Toast.LENGTH_SHORT).show()
            }
        } else {
            PairingTrace.parsed(payload)
            settings.syncCode = payload.code
            scope.launch {
                busy = true
                PairingTrace.connecting(payload)
                val peer = LanDiscovery.Peer(payload.name, payload.host, payload.port)
                val attempt = runCatching {
                    // Pair on a separate connection so an in-flight background
                    // sync cannot postpone the desktop's confirmation dialog.
                    if (!service.pairWith(peer)) throw LanError.PairingDenied
                    service.connectAndSync(peer)
                }
                val ok = attempt.isSuccess
                val failure = attempt.exceptionOrNull()
                val needsConfirmation = failure is LanError.InitialSyncConfirmationRequired
                busy = false
                if (!ok && !needsConfirmation) {
                    PairingTrace.failed(service.status.value, failure)
                } else {
                    PairingTrace.connected(service.status.value)
                }
                if (ok || needsConfirmation) {
                    // Pairing enables auto reconnect in the service.
                    autoConnect = settings.autoConnectEnabled
                } else {
                    val reason = settings.lanSyncMeta.message.takeIf { it.isNotBlank() }
                        ?: failure?.message?.takeIf { it.isNotBlank() }
                        ?: failure?.javaClass?.simpleName
                        ?: service.status.value
                    Toast.makeText(
                        context,
                        resources.getString(R.string.note_sync_scan_failed, reason),
                        Toast.LENGTH_LONG,
                    ).show()
                }
                val paired = !settings.permanentKeyFor(payload.name).isNullOrBlank()
                // Keep the temporary code only when a legacy server paired
                // successfully without issuing a permanent key.
                if (paired || (!ok && !needsConfirmation)) {
                    settings.syncCode = ""
                }
            }
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            scanLauncher.launch(scanOptions)
        } else {
            Toast.makeText(context, R.string.note_sync_camera_denied, Toast.LENGTH_SHORT).show()
        }
    }

    fun startScan() {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            scanLauncher.launch(scanOptions)
        } else {
            permissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    LaunchedEffect(Unit) { service.startDiscovery() }
    DisposableEffect(Unit) {
        onDispose { service.stopDiscovery() }
    }

    fun run(block: suspend () -> Unit) {
        scope.launch {
            busy = true
            runCatching { block() }
            busy = false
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
                stringResource(R.string.settings_notes_sync_options),
                style = MaterialTheme.typography.titleLarge,
                color = c.ink,
                modifier = Modifier.weight(1f),
            )
            if (busy) {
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
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 14.dp),
        ) {
            SectionLabel(stringResource(R.string.note_sync_status))
            SettingsGroup {
                SettingsRow(
                    label = stringResource(R.string.note_sync_status),
                    description = status,
                    trailing = {
                        Pill(
                            stringResource(if (connected) R.string.note_sync_connected else R.string.note_sync_offline),
                            if (connected) c.green else c.ink3,
                            if (connected) c.greenSoft else c.surface2,
                        )
                    },
                )
                RowDivider()
                SettingsRow(
                    label = stringResource(R.string.note_sync_last),
                    description = summary?.let {
                        stringResource(R.string.note_sync_summary, it.uploaded, it.downloaded, it.conflicts)
                    } ?: stringResource(R.string.note_sync_never),
                    trailing = {},
                )
            }
            Row(
                Modifier.fillMaxWidth().padding(vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                TextButton(
                    onClick = { run { service.syncNow() } },
                    enabled = !busy && connected,
                ) {
                    Text(stringResource(R.string.note_sync_now), color = if (connected) c.accent else c.ink3)
                }
                TextButton(
                    onClick = {
                        service.disconnect()
                        service.stopDiscovery()
                    },
                    enabled = connected,
                ) {
                    Text(stringResource(R.string.note_sync_disconnect), color = c.ink2)
                }
            }

            SectionLabel(stringResource(R.string.note_sync_pair_device))
            SettingsGroup {
                SettingsRow(
                    label = stringResource(R.string.note_sync_scan_qr),
                    description = stringResource(R.string.note_sync_scan_desc),
                    onClick = ::startScan,
                    trailing = {
                        Text(
                            stringResource(R.string.note_sync_scan),
                            fontFamily = PlexSans,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 12.sp,
                            color = c.accent,
                        )
                    },
                )
            }

            SectionLabel(stringResource(R.string.note_sync_devices))
            SettingsGroup {
                val pairedDevices = settings.lanPermanentKeys.keys
                if (pairedDevices.isEmpty()) {
                    SettingsRow(
                        label = stringResource(R.string.note_sync_no_devices),
                        description = stringResource(R.string.note_sync_no_devices_desc),
                        trailing = {},
                    )
                } else {
                    pairedDevices.forEachIndexed { index, name ->
                        if (index > 0) RowDivider()
                        SettingsRow(
                            label = name,
                            description = stringResource(R.string.note_sync_paired),
                            trailing = {
                                TextButton(onClick = { run { service.forgetOneDevice(name) } }) {
                                    Text(
                                        stringResource(R.string.note_sync_forget),
                                        fontFamily = PlexSans,
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 12.sp,
                                        color = c.red,
                                    )
                                }
                            },
                        )
                    }
                }
            }

            SectionLabel(stringResource(R.string.note_sync_options))
            SettingsGroup {
                ToggleRow(
                    label = stringResource(R.string.note_sync_auto_connect),
                    checked = autoConnect,
                    onToggle = {
                        autoConnect = it
                        settings.autoConnectEnabled = it
                    },
                )
                RowDivider()
                ToggleRow(
                    label = stringResource(R.string.note_sync_background),
                    checked = background,
                    onToggle = {
                        background = it
                        settings.lanBackgroundSyncEnabled = it
                        NotesSyncScheduler.configure(context, it, updateExisting = true)
                    },
                )
                RowDivider()
                ToggleRow(
                    label = stringResource(R.string.note_sync_attachments),
                    checked = attachments,
                    onToggle = {
                        attachments = it
                        settings.syncAttachmentsEnabled = it
                    },
                )
                RowDivider()
                ToggleRow(
                    label = stringResource(R.string.note_sync_history),
                    checked = history,
                    onToggle = {
                        history = it
                        settings.historySyncEnabled = it
                    },
                )
            }

            SectionLabel(stringResource(R.string.note_sync_conflicts))
            if (conflictRecords.isNotEmpty()) {
                val deleted = conflictRecords.count {
                    it.conflictType == ConflictType.DELETE_MODIFY ||
                        it.conflictType == ConflictType.MODIFY_DELETE ||
                        it.kind == "bulk-delete-guard"
                }
                Text(
                    stringResource(
                        R.string.note_sync_conflict_summary,
                        conflictRecords.size,
                        conflictRecords.size - deleted,
                        deleted,
                    ),
                    fontFamily = PlexMono,
                    fontSize = 11.sp,
                    color = c.ink3,
                    modifier = Modifier.padding(horizontal = 15.dp, vertical = 2.dp),
                )
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 10.dp),
                    horizontalArrangement = Arrangement.End,
                ) {
                    TextButton(
                        onClick = { batchChoice = ConflictChoice.KEEP_LOCAL },
                        enabled = !busy,
                    ) {
                        Text(
                            stringResource(R.string.note_sync_keep_all_local),
                            color = c.accent,
                            fontSize = 12.sp,
                        )
                    }
                    TextButton(
                        onClick = { batchChoice = ConflictChoice.KEEP_REMOTE },
                        enabled = !busy,
                    ) {
                        Text(
                            stringResource(R.string.note_sync_keep_all_remote),
                            color = c.accent,
                            fontSize = 12.sp,
                        )
                    }
                }
            }
            SectionLabel(stringResource(R.string.note_sync_diagnostics))
            SettingsGroup {
                SettingsRow(
                    label = stringResource(R.string.note_sync_diagnostics_title),
                    description = stringResource(R.string.note_sync_diagnostics_desc),
                    trailing = {
                        TextButton(onClick = { diagnostics = service.diagnostics() }) {
                            Text(stringResource(R.string.note_sync_diagnostics_open), color = c.accent)
                        }
                    },
                )
            }
            SettingsGroup {
                if (conflictRecords.isEmpty()) {
                    SettingsRow(
                        label = stringResource(R.string.note_sync_no_conflicts),
                        trailing = {},
                    )
                } else {
                    conflictRecords.forEachIndexed { index, record ->
                        if (index > 0) RowDivider()
                        ConflictRow(
                            record = record,
                            onPreview = { previewRecord = record },
                            onResolve = { choice ->
                                run {
                                    val result = conflicts.resolveConflict(record, choice)
                                    if (result.failedPaths.isNotEmpty()) {
                                        Toast.makeText(
                                            context,
                                            R.string.note_sync_conflict_failed,
                                            Toast.LENGTH_LONG,
                                        ).show()
                                    } else {
                                        Toast.makeText(
                                            context,
                                            R.string.conflict_resolved,
                                            Toast.LENGTH_SHORT,
                                        ).show()
                                    }
                                }
                            },
                        )
                    }
                }
            }
            Box(Modifier.size(1.dp).padding(bottom = 24.dp))
        }
    }

    LaunchedEffect(previewRecord) {
        previewSides = null
        previewRecord?.let { record -> previewSides = conflicts.conflictSides(record) }
    }

    diagnostics?.let { text ->
        AlertDialog(
            onDismissRequest = { diagnostics = null },
            title = { Text(stringResource(R.string.note_sync_diagnostics_title)) },
            text = {
                Text(
                    text,
                    fontFamily = PlexMono,
                    fontSize = 11.sp,
                    modifier = Modifier
                        .heightIn(max = 420.dp)
                        .verticalScroll(rememberScrollState()),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val share = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_SUBJECT, resources.getString(R.string.app_name))
                        putExtra(Intent.EXTRA_TEXT, text)
                    }
                    context.startActivity(Intent.createChooser(share, null))
                }) {
                    Text(stringResource(R.string.note_sync_diagnostics_share))
                }
            },
            dismissButton = {
                TextButton(onClick = { diagnostics = null }) {
                    Text(stringResource(R.string.note_sync_initial_cancel))
                }
            },
        )
    }

    batchChoice?.let { choice ->
        val label = stringResource(
            if (choice == ConflictChoice.KEEP_LOCAL) {
                R.string.note_sync_keep_all_local
            } else {
                R.string.note_sync_keep_all_remote
            },
        )
        AlertDialog(
            onDismissRequest = { if (!busy) batchChoice = null },
            title = { Text(stringResource(R.string.note_sync_resolve_all_title)) },
            text = {
                Text(
                    stringResource(
                        R.string.note_sync_resolve_all_body,
                        label,
                        conflictRecords.size,
                    ),
                )
            },
            confirmButton = {
                TextButton(
                    enabled = !busy,
                    onClick = {
                        val records = conflictRecords
                        batchChoice = null
                        run {
                            val result = conflicts.resolveConflicts(records, choice)
                            if (result.failedPaths.isNotEmpty()) {
                                Toast.makeText(
                                    context,
                                    R.string.note_sync_conflict_failed,
                                    Toast.LENGTH_LONG,
                                ).show()
                            } else {
                                Toast.makeText(
                                    context,
                                    resources.getString(
                                        R.string.note_sync_resolve_all_done,
                                        records.size,
                                    ),
                                    Toast.LENGTH_SHORT,
                                ).show()
                            }
                        }
                    },
                ) {
                    Text(stringResource(R.string.note_sync_resolve_all_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { batchChoice = null }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }

    firstSync?.let { preview ->
        AlertDialog(
            onDismissRequest = { if (!busy) service.cancelInitialSync() },
            title = { Text(stringResource(R.string.note_sync_initial_title)) },
            text = {
                @Composable
                fun sample(label: Int, total: Int, paths: List<String>) {
                    if (paths.isEmpty()) return
                    Text(
                        stringResource(label, total),
                        fontFamily = PlexMono,
                        fontSize = 11.sp,
                        color = c.ink3,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                    Text(
                        paths.joinToString("\n"),
                        fontFamily = PlexMono,
                        fontSize = 10.5.sp,
                        color = c.ink2,
                    )
                }
                Column {
                    Text(
                        stringResource(
                            R.string.note_sync_initial_body,
                            preview.localFiles,
                            preview.remoteFiles,
                            preview.peerName,
                            preview.localOnly,
                            preview.remoteOnly,
                            preview.modified,
                        ),
                    )
                    sample(
                        R.string.note_sync_initial_local_sample,
                        preview.localOnly,
                        preview.localOnlySamples,
                    )
                    sample(
                        R.string.note_sync_initial_remote_sample,
                        preview.remoteOnly,
                        preview.remoteOnlySamples,
                    )
                    sample(
                        R.string.note_sync_initial_modified_sample,
                        preview.modified,
                        preview.modifiedSamples,
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !busy,
                    onClick = {
                        service.confirmInitialSync()
                        run { service.syncNow() }
                    },
                ) {
                    Text(stringResource(R.string.note_sync_initial_confirm))
                }
            },
            dismissButton = {
                TextButton(
                    enabled = !busy,
                    onClick = { service.cancelInitialSync() },
                ) {
                    Text(stringResource(R.string.note_sync_initial_cancel))
                }
            },
        )
    }

    previewRecord?.let { record ->
        val sides = previewSides
        @Composable
        fun sideText(text: String?, deleted: Boolean): String = when {
            deleted -> stringResource(R.string.note_sync_conflict_deleted)
            text != null -> text
            else -> stringResource(R.string.note_sync_conflict_unavailable)
        }
        AlertDialog(
            onDismissRequest = { previewRecord = null },
            title = { Text(stringResource(R.string.note_sync_conflict_view_title)) },
            text = {
                Column(
                    Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                ) {
                    Text(
                        record.path,
                        fontFamily = PlexMono,
                        fontSize = 11.5.sp,
                        color = c.ink,
                    )
                    SectionLabel(stringResource(R.string.note_sync_conflict_local))
                    sides?.localModifiedAt?.let { modifiedAt ->
                        Text(
                            formatConflictTime(modifiedAt),
                            fontFamily = PlexMono,
                            fontSize = 10.5.sp,
                            color = c.ink3,
                        )
                    }
                    Text(
                        if (sides == null) stringResource(R.string.note_sync_conflict_unavailable)
                        else sideText(sides.local, sides.localDeleted),
                        fontFamily = PlexMono,
                        fontSize = 11.5.sp,
                        color = c.ink2,
                    )
                    SectionLabel(stringResource(R.string.note_sync_conflict_remote))
                    sides?.remoteModifiedAt?.let { modifiedAt ->
                        Text(
                            formatConflictTime(modifiedAt),
                            fontFamily = PlexMono,
                            fontSize = 10.5.sp,
                            color = c.ink3,
                        )
                    }
                    Text(
                        if (sides == null) stringResource(R.string.note_sync_conflict_unavailable)
                        else sideText(sides.remote, sides.remoteDeleted),
                        fontFamily = PlexMono,
                        fontSize = 11.5.sp,
                        color = c.ink2,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { previewRecord = null }) {
                    Text(stringResource(EditorUiR.string.action_close))
                }
            },
        )
    }
}

private fun formatConflictTime(modifiedAt: Long): String =
    DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
        .format(Date(modifiedAt))

@Composable
private fun ConflictRow(
    record: SyncConflictRecord,
    onPreview: () -> Unit,
    onResolve: (ConflictChoice) -> Unit,
) {
    val c = MaterialTheme.grove
    Column(Modifier.fillMaxWidth().padding(horizontal = 15.dp, vertical = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                record.path,
                fontFamily = PlexMono,
                fontSize = 11.5.sp,
                color = c.ink,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onPreview) {
                Text(
                    stringResource(R.string.note_sync_conflict_view),
                    color = c.accent,
                    fontSize = 11.5.sp,
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            TextButton(onClick = { onResolve(ConflictChoice.KEEP_LOCAL) }) {
                Text(stringResource(R.string.note_sync_keep_local), color = c.accent, fontSize = 12.sp)
            }
            TextButton(onClick = { onResolve(ConflictChoice.KEEP_REMOTE) }) {
                Text(stringResource(R.string.note_sync_keep_remote), color = c.accent, fontSize = 12.sp)
            }
            TextButton(onClick = { onResolve(ConflictChoice.KEEP_BOTH) }) {
                Text(stringResource(R.string.note_sync_keep_both), color = c.ink2, fontSize = 12.sp)
            }
        }
    }
}
