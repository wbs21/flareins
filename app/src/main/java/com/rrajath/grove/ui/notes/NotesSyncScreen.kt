package com.rrajath.grove.ui.notes

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.flareins.app.data.NotesSyncSettings
import com.flareins.app.data.RecoveryManager
import com.flareins.app.lan.ConflictChoice
import com.flareins.app.lan.LanService
import com.flareins.app.lan.SyncCodePolicy
import com.flareins.app.lan.SyncConflictRecord
import com.rrajath.grove.R
import com.rrajath.grove.notes.NotesSyncScheduler
import com.rrajath.grove.ui.components.GroveTopBar
import com.rrajath.grove.ui.components.Pill
import com.rrajath.grove.ui.screens.IconGlyph
import com.rrajath.grove.ui.screens.settings.RowDivider
import com.rrajath.grove.ui.screens.settings.SectionLabel
import com.rrajath.grove.ui.screens.settings.SettingsGroup
import com.rrajath.grove.ui.screens.settings.SettingsRow
import com.rrajath.grove.ui.screens.settings.ToggleRow
import com.rrajath.grove.ui.theme.PlexMono
import com.rrajath.grove.ui.theme.PlexSans
import com.rrajath.grove.ui.theme.grove
import com.rrajath.grove.ui.util.backArrowGlyph
import kotlinx.coroutines.launch

/**
 * Notes-only LAN sync. The screen is a thin Bloom-styled shell over
 * [LanService]; the service itself is rooted at `notes/` and has no path to
 * the task vault.
 */
@Composable
fun NotesSyncScreen(
    service: LanService,
    settings: NotesSyncSettings,
    conflicts: RecoveryManager,
    onBack: () -> Unit,
) {
    val c = MaterialTheme.grove
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val status by service.status.collectAsStateWithLifecycle()
    val connected by service.connected.collectAsStateWithLifecycle()
    val peers by service.peers.collectAsStateWithLifecycle()
    val conflictRecords by service.conflicts.collectAsStateWithLifecycle()
    val summary by service.lastSummary.collectAsStateWithLifecycle()

    var code by remember { mutableStateOf(settings.syncCode) }
    var busy by remember { mutableStateOf(false) }
    var autoConnect by remember { mutableStateOf(settings.autoConnectEnabled) }
    var background by remember { mutableStateOf(settings.lanBackgroundSyncEnabled) }
    var attachments by remember { mutableStateOf(settings.syncAttachmentsEnabled) }
    var history by remember { mutableStateOf(settings.historySyncEnabled) }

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
        GroveTopBar(
            leading = { IconGlyph(backArrowGlyph(), onClick = onBack) },
            title = {
                Text(
                    stringResource(R.string.note_sync),
                    style = MaterialTheme.typography.titleLarge,
                    color = c.ink,
                    modifier = Modifier.padding(start = 4.dp),
                )
            },
            actions = {
                if (busy) {
                    CircularProgressIndicator(
                        color = c.accent,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(20.dp),
                    )
                }
            },
        )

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

            SectionLabel(stringResource(R.string.note_sync_code))
            SettingsGroup {
                Column(Modifier.padding(horizontal = 15.dp, vertical = 12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(9.dp))
                                .background(c.surface2)
                                .padding(horizontal = 10.dp, vertical = 9.dp),
                        ) {
                            BasicTextField(
                                value = code,
                                onValueChange = { code = it },
                                singleLine = true,
                                textStyle = TextStyle(
                                    fontFamily = PlexMono,
                                    fontSize = 13.sp,
                                    color = c.ink,
                                ),
                                cursorBrush = SolidColor(c.accent),
                                decorationBox = { inner ->
                                    if (code.isEmpty()) {
                                        Text(
                                            stringResource(R.string.note_sync_code_hint),
                                            fontFamily = PlexSans,
                                            fontSize = 12.sp,
                                            color = c.ink3,
                                        )
                                    }
                                    inner()
                                },
                            )
                        }
                        TextButton(
                            onClick = {
                                settings.syncCode = code.trim()
                                service.stopDiscovery()
                                service.startDiscovery()
                            },
                            enabled = code.isBlank() || SyncCodePolicy.validate(code) == null,
                        ) {
                            Text(stringResource(R.string.note_sync_save_code), color = c.accent)
                        }
                    }
                    val error = if (code.isBlank()) null else SyncCodePolicy.validate(code)
                    Text(
                        error ?: stringResource(R.string.note_sync_code_hint),
                        fontFamily = PlexSans,
                        fontSize = 11.5.sp,
                        color = if (error != null) c.red else c.ink3,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
            }

            SectionLabel(stringResource(R.string.note_sync_devices))
            SettingsGroup {
                if (peers.isEmpty()) {
                    SettingsRow(
                        label = stringResource(R.string.note_sync_searching),
                        trailing = {
                            CircularProgressIndicator(
                                color = c.accent,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(16.dp),
                            )
                        },
                    )
                } else {
                    peers.forEach { peer ->
                        SettingsRow(
                            label = peer.name,
                            description = "${peer.host}:${peer.port}",
                            onClick = { run { service.connectAndSync(peer) } },
                            trailing = {
                                Text(
                                    stringResource(R.string.note_sync_connect),
                                    fontFamily = PlexSans,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 12.sp,
                                    color = c.accent,
                                )
                            },
                        )
                    }
                }
                settings.lanPermanentKeys.keys.forEach { name ->
                    RowDivider()
                    SettingsRow(
                        label = name,
                        description = stringResource(R.string.note_sync_paired),
                        onClick = { run { service.forgetOneDevice(name) } },
                        trailing = {
                            Text(
                                stringResource(R.string.note_sync_forget),
                                fontFamily = PlexSans,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 12.sp,
                                color = c.red,
                            )
                        },
                    )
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
                            onResolve = { choice -> run { conflicts.resolveConflict(record, choice) } },
                        )
                    }
                }
            }
            Box(Modifier.size(1.dp).padding(bottom = 24.dp))
        }
    }
}

@Composable
private fun ConflictRow(record: SyncConflictRecord, onResolve: (ConflictChoice) -> Unit) {
    val c = MaterialTheme.grove
    Column(Modifier.fillMaxWidth().padding(horizontal = 15.dp, vertical = 10.dp)) {
        Text(
            record.path,
            fontFamily = PlexMono,
            fontSize = 11.5.sp,
            color = c.ink,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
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
