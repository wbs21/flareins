package com.rrajath.grove.ui.settings

import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.flareins.app.data.NotesSyncSettings
import com.rrajath.grove.BuildConfig
import com.rrajath.grove.R
import com.rrajath.grove.settings.GroveSettings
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
import java.time.format.DateTimeFormatter

/**
 * FlareIns' intentional settings surface: only the five decisions a user
 * actually makes. Bloom's capture/dailies/clocking/roam/attachment/sync-log
 * pages remain in the codebase for now but are not reachable from here.
 */
@Composable
fun FlareInsSettingsScreen(
    settings: GroveSettings,
    notesSyncSettings: NotesSyncSettings,
    onBack: () -> Unit,
    onOpenNotesSync: () -> Unit,
    onOpenReminders: () -> Unit,
    onOpenAppearance: () -> Unit,
    onSetRemindersEnabled: (Boolean) -> Unit,
) {
    val c = MaterialTheme.grove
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
        GroveTopBar(
            leading = { IconGlyph(backArrowGlyph(), onClick = onBack) },
            title = {
                Text(
                    stringResource(R.string.nav_settings),
                    style = MaterialTheme.typography.titleLarge,
                    color = c.ink,
                    modifier = Modifier.padding(start = 4.dp),
                )
            },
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
                    label = stringResource(R.string.settings_storage_notes),
                    description = "notes/",
                    trailing = {},
                )
                RowDivider()
                SettingsRow(
                    label = stringResource(R.string.settings_storage_tasks),
                    description = "tasks/",
                    trailing = {},
                )
            }

            SectionLabel(stringResource(R.string.settings_notes_sync))
            SettingsGroup {
                SettingsRow(
                    label = stringResource(R.string.settings_notes_sync),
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
            }
        }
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
