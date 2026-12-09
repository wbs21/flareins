package com.rrajath.grove.ui

import androidx.compose.animation.AnimatedContentScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavGraphBuilder
import com.rrajath.grove.coremodel.settings.GroveSettings
import com.rrajath.grove.ui.nav.Routes
import com.rrajath.grove.ui.nav.screen
import com.rrajath.grove.ui.screens.settings.LocalSettingsHighlight
import com.rrajath.grove.ui.screens.settings.SettingsAppearanceScreen
import com.rrajath.grove.ui.screens.settings.SettingsCaptureTemplatesScreen
import com.rrajath.grove.ui.screens.settings.SettingsRemindersScreen
import com.rrajath.grove.ui.settings.FlareInsBackupScreen
import com.rrajath.grove.ui.settings.FlareInsSettingsScreen

internal fun NavGraphBuilder.groveSettingsGraph(
    navController: androidx.navigation.NavHostController,
    settings: GroveSettings,
    viewModel: AppViewModel,
    notesSyncSettings: com.flareins.app.data.NotesSyncSettings,
) {
            screen(Routes.SETTINGS) {
                FlareInsSettingsScreen(
                    settings = settings,
                    notesSyncSettings = notesSyncSettings,
                    onBack = { navController.popBackStack() },
                    onOpenNotesSync = { navController.navigate(Routes.SETTINGS_NOTES_SYNC) },
                    onOpenBackup = { navController.navigate(Routes.SETTINGS_VAULT_BACKUP) },
                    onOpenReminders = { navController.navigate(Routes.SETTINGS_REMINDERS) },
                    onOpenAppearance = { navController.navigate(Routes.SETTINGS_APPEARANCE) },
                    onSetRemindersEnabled = viewModel::setRemindersEnabled,
                )
            }
            settingsScreen(Routes.SETTINGS_APPEARANCE) {
                SettingsAppearanceScreen(
                    settings = settings,
                    onBack = { navController.popBackStack() },
                    onSetThemeMode = viewModel::setThemeMode,
                    onSetLightTheme = viewModel::setLightTheme,
                    onSetDarkTheme = viewModel::setDarkTheme,
                    onSetSyncAppIconWithTheme = viewModel::setSyncAppIconWithTheme,
                    onSetAppFontSize = viewModel::setAppFontSize,
                    onSetUiDateLocale = viewModel::setUiDateLocale,
                )
            }
            settingsScreen(Routes.SETTINGS_CAPTURE_TEMPLATES) {
                SettingsCaptureTemplatesScreen(
                    settings = settings,
                    onBack = { navController.popBackStack() },
                    onEditTemplate = { id ->
                        navController.navigate(Routes.templateEdit(id ?: Routes.NEW_TEMPLATE_ID))
                    },
                    onSetCaptureNotification = viewModel::setCaptureNotification,
                )
            }
            settingsScreen(Routes.SETTINGS_REMINDERS) {
                SettingsRemindersScreen(
                    settings = settings,
                    onBack = { navController.popBackStack() },
                    onSetRemindersEnabled = viewModel::setRemindersEnabled,
                    onSetMorningBriefEnabled = viewModel::setMorningBriefEnabled,
                    onSetNotifyUntimedTasks = viewModel::setNotifyUntimedTasks,
                    onSetDefaultReminderTime = viewModel::setDefaultReminderTime,
                    onSetReminderLeadTime = viewModel::setReminderLeadTime,
                )
            }
            screen(Routes.SETTINGS_VAULT_BACKUP) {
                FlareInsBackupScreen(onBack = { navController.popBackStack() })
            }
}

/**
 * A settings page that Settings search can open on one setting: registers
 * [Routes.settingsPagePattern] and hands the page its `highlight` argument
 * (read by `SettingsPageScaffold`) through [LocalSettingsHighlight].
 */
private fun NavGraphBuilder.settingsScreen(
    route: String,
    content: @Composable AnimatedContentScope.(NavBackStackEntry) -> Unit,
) {
    screen(Routes.settingsPagePattern(route)) { entry ->
        CompositionLocalProvider(LocalSettingsHighlight provides entry.arguments?.getString("highlight")) {
            content(entry)
        }
    }
}
