package com.rrajath.grove.ui.settings

import android.content.Intent
import android.text.format.DateUtils
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import com.flareins.app.data.NotesSyncSettings
import com.rrajath.grove.BuildConfig
import com.rrajath.grove.GroveApplication
import com.rrajath.grove.R
import com.rrajath.grove.coremodel.settings.GroveSettings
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
import com.rrajath.grove.coreui.ui.util.closeApp
import com.rrajath.grove.vault.SafVault
import com.rrajath.grove.vault.SafVaultRoots
import com.rrajath.grove.vault.VaultLocation
import com.rrajath.grove.vault.VaultMigration
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.launch

/**
 * FlareIns' intentional settings surface: only the five decisions a user
 * actually makes. The retired capture/dailies/clocking/roam/attachment/sync-log
 * pages remain in the codebase for now but are not reachable from here.
 */
@Composable
fun FlareInsSettingsScreen(
    settings: GroveSettings,
    notesSyncSettings: NotesSyncSettings,
    onBack: () -> Unit,
    onOpenNotesSync: () -> Unit,
    onOpenBackup: () -> Unit,
    onOpenReminders: () -> Unit,
    onOpenAppearance: () -> Unit,
    onSetRemindersEnabled: (Boolean) -> Unit,
) {
    val c = MaterialTheme.grove
    val context = LocalContext.current
    val resources = LocalResources.current
    val app = context.applicationContext as GroveApplication
    val scope = rememberCoroutineScope()
    var vaultLocation by remember { mutableStateOf(VaultLocation.load(context)) }
    var vaultWorking by remember { mutableStateOf(false) }
    var restartRequired by remember { mutableStateOf(false) }
    var confirmVaultChange by remember { mutableStateOf(false) }
    var showLicenses by remember { mutableStateOf(false) }

    val currentVaultLabel = (vaultLocation.root?.let(SafVault::displayPath) ?: "")
        .ifBlank { stringResource(R.string.settings_vault_app_storage) }

    val folderPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val persisted = runCatching {
            context.contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
        }.isSuccess
        if (!persisted) {
            Toast.makeText(context, R.string.settings_vault_failed, Toast.LENGTH_LONG).show()
            return@rememberLauncherForActivityResult
        }
        scope.launch {
            vaultWorking = true
            val roots = SafVault.prepare(context, uri, resources.getString(R.string.app_name))
            val copied = roots != null &&
                VaultMigration.privateToSaf(
                    context,
                    roots,
                    app.tasksRoot,
                    app.notesRoot,
                    app.checkinsRoot,
                    app.accountRoot,
                )
            vaultWorking = false
            if (roots == null || !copied) {
                Toast.makeText(context, R.string.settings_vault_failed, Toast.LENGTH_LONG).show()
                return@launch
            }
            VaultLocation.save(context, roots)
            app.settingsRepository.setVaultTreeUri(roots.root.toString())
            vaultLocation = VaultLocation.load(context)
            restartRequired = true
        }
    }

    val syncMeta = notesSyncSettings.lanSyncMeta
    val syncDescription = when {
        syncMeta.at > 0L -> {
            val device = syncMeta.device ?: stringResource(R.string.settings_notes_sync_device)
            val whenText = DateUtils.getRelativeTimeSpanString(
                syncMeta.at,
                System.currentTimeMillis(),
                DateUtils.MINUTE_IN_MILLIS,
            ).toString()
            stringResource(R.string.settings_notes_sync_last, device, whenText)
        }
        notesSyncSettings.lanPermanentKeys.isEmpty() && notesSyncSettings.syncCode.isBlank() ->
            stringResource(R.string.settings_notes_sync_not_configured)
        else -> stringResource(R.string.settings_notes_sync_ready)
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(c.bg),
    ) {
        Text(
            stringResource(R.string.nav_settings),
            style = MaterialTheme.typography.titleLarge,
            color = c.ink,
            modifier = Modifier.padding(start = 14.dp, top = 6.dp),
        )

        Column(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 14.dp),
        ) {
            SectionLabel(stringResource(R.string.settings_storage))
            SettingsGroup {
                SettingsRow(
                    label = stringResource(R.string.settings_backup_row),
                    description = stringResource(R.string.settings_backup_row_desc),
                    onClick = onOpenBackup,
                    trailing = { Chevron() },
                )
            }

            SectionLabel(stringResource(R.string.settings_notes_sync))
            SettingsGroup {
                SettingsRow(
                    label = stringResource(R.string.settings_notes_sync_options),
                    description = syncDescription,
                    onClick = onOpenNotesSync,
                    trailing = {
                        Pill(
                            stringResource(
                                if (syncMeta.ok) R.string.settings_notes_sync_ok
                                else R.string.settings_notes_sync_idle,
                            ),
                            if (syncMeta.ok) c.green else c.ink3,
                            if (syncMeta.ok) c.greenSoft else c.surface2,
                        )
                    },
                )
            }

            SectionLabel(stringResource(R.string.settings_reminders_title))
            SettingsGroup {
                ToggleRow(
                    label = stringResource(R.string.settings_reminders_enable),
                    checked = settings.remindersEnabled,
                    onToggle = onSetRemindersEnabled,
                )
                RowDivider()
                SettingsRow(
                    label = stringResource(R.string.settings_reminders_default_time),
                    description = settings.defaultReminderTime.format(
                        DateTimeFormatter.ofPattern("HH:mm"),
                    ),
                    onClick = onOpenReminders,
                    trailing = { Chevron() },
                )
            }

            SectionLabel(stringResource(R.string.settings_appearance))
            SettingsGroup {
                SettingsRow(
                    label = stringResource(R.string.settings_appearance_theme),
                    onClick = onOpenAppearance,
                    trailing = { Chevron() },
                )
            }

            SectionLabel(stringResource(R.string.settings_about))
            SettingsGroup {
                SettingsRow(
                    label = stringResource(R.string.settings_about_version, BuildConfig.VERSION_NAME),
                    trailing = {},
                )
                RowDivider()
                SettingsRow(
                    label = stringResource(R.string.settings_about_bloom),
                    description = stringResource(R.string.settings_about_bloom_desc),
                    onClick = {
                        runCatching {
                            context.startActivity(
                                Intent(
                                    Intent.ACTION_VIEW,
                                    "https://github.com/rrajath/bloom".toUri(),
                                ),
                            )
                        }
                    },
                    trailing = { Chevron() },
                )
                RowDivider()
                SettingsRow(
                    label = stringResource(R.string.settings_about_licenses),
                    description = stringResource(R.string.settings_about_licenses_desc),
                    onClick = { showLicenses = true },
                    trailing = { Chevron() },
                )
            }

            // Rare, destructive storage change: keep it at the very bottom, and
            // make the current location explicit before the user can open the
            // system folder picker.
            SectionLabel(stringResource(R.string.settings_advanced))
            SettingsGroup {
                SettingsRow(
                    label = stringResource(R.string.settings_vault_folder),
                    description = stringResource(
                        R.string.settings_vault_folder_desc,
                        currentVaultLabel,
                    ),
                    onClick = if (vaultWorking) null else ({ confirmVaultChange = true }),
                    trailing = {
                        if (vaultWorking) {
                            CircularProgressIndicator(
                                color = c.accent,
                                strokeWidth = 2.dp,
                                modifier = Modifier.padding(4.dp),
                            )
                        } else {
                            Chevron()
                        }
                    },
                )
                if (vaultLocation.isCustom) {
                    RowDivider()
                    SettingsRow(
                        label = stringResource(R.string.settings_vault_reset),
                        onClick = if (vaultWorking) null else ({
                            scope.launch {
                                vaultWorking = true
                                val current = vaultLocation
                                val root = current.root
                                val flare = current.flareDocId
                                val tasks = current.tasksDocId
                                val notes = current.notesDocId
                                val copied = if (root != null && flare != null && tasks != null && notes != null) {
                                    val checkins = current.checkinsDocId
                                        ?: SafVault.ensureChild(context, root, flare, "checkins")
                                    val account = current.accountDocId
                                        ?: SafVault.ensureChild(context, root, flare, "account")
                                    VaultMigration.safToPrivate(
                                        context,
                                        SafVaultRoots(root, flare, tasks, notes, checkins, account),
                                        app.tasksRoot,
                                        app.notesRoot,
                                        app.checkinsRoot,
                                        app.accountRoot,
                                    )
                                } else {
                                    true
                                }
                                if (!copied) {
                                    vaultWorking = false
                                    Toast.makeText(
                                        context,
                                        R.string.settings_vault_failed,
                                        Toast.LENGTH_LONG,
                                    ).show()
                                    return@launch
                                }
                                VaultLocation.clear(context)
                                app.settingsRepository.clearVaultTreeUri()
                                vaultLocation = VaultLocation.load(context)
                                vaultWorking = false
                                restartRequired = true
                            }
                        }),
                        trailing = {},
                    )
                }
            }
        }
    }

    if (confirmVaultChange) {
        AlertDialog(
            onDismissRequest = { confirmVaultChange = false },
            title = { Text(stringResource(R.string.settings_vault_change_title)) },
            text = {
                Text(
                    stringResource(
                        R.string.settings_vault_change_message,
                        currentVaultLabel,
                    ),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmVaultChange = false
                        folderPicker.launch(null)
                    },
                ) {
                    Text(stringResource(R.string.settings_vault_change_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmVaultChange = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }

    if (restartRequired) {
        AlertDialog(
            onDismissRequest = {},
            title = { Text(stringResource(R.string.settings_vault_restart_title)) },
            text = { Text(stringResource(R.string.settings_vault_restart_message)) },
            confirmButton = {
                TextButton(onClick = { context.closeApp() }) {
                    Text(stringResource(R.string.settings_vault_restart_button))
                }
            },
        )
    }

    if (showLicenses) {
        OpenSourceLicensesDialog(onDismiss = { showLicenses = false })
    }
}

@Composable
private fun Chevron() {
    Text(
        "›",
        fontFamily = PlexMono,
        fontSize = 18.sp,
        fontWeight = FontWeight.Normal,
        color = MaterialTheme.grove.ink3,
    )
}
