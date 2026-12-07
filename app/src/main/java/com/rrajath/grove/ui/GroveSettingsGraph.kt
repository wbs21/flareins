package com.rrajath.grove.ui

import androidx.compose.animation.AnimatedContentScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavGraphBuilder
import com.rrajath.grove.R
import com.rrajath.grove.settings.GroveSettings
import com.rrajath.grove.ui.attach.AttachFolderMoveSheet
import com.rrajath.grove.ui.nav.Routes
import com.rrajath.grove.ui.nav.screen
import com.rrajath.grove.ui.screens.RefileSheet
import com.rrajath.grove.ui.screens.settings.LocalSettingsHighlight
import com.rrajath.grove.ui.screens.settings.SettingsAgendaScreen
import com.rrajath.grove.ui.screens.settings.SettingsAttachmentsScreen
import com.rrajath.grove.ui.screens.settings.SettingsAppearanceScreen
import com.rrajath.grove.ui.screens.settings.SettingsBackupScreen
import com.rrajath.grove.ui.screens.settings.SettingsBugReportScreen
import com.rrajath.grove.ui.screens.settings.SettingsCaptureTemplatesScreen
import com.rrajath.grove.ui.screens.settings.SettingsClockingScreen
import com.rrajath.grove.ui.screens.settings.SettingsDeveloperScreen
import com.rrajath.grove.ui.screens.settings.SettingsNotebooksScreen
import com.rrajath.grove.ui.screens.settings.SettingsNotesScreen
import com.rrajath.grove.ui.screens.settings.SettingsRemindersScreen
import com.rrajath.grove.ui.screens.settings.SettingsRoamScreen
import com.rrajath.grove.ui.screens.settings.SettingsSharingScreen
import com.rrajath.grove.ui.screens.settings.SettingsSyncScreen
import com.rrajath.grove.ui.screens.settings.SettingsTipsScreen
import com.rrajath.grove.ui.screens.settings.SettingsWhatsNewScreen
import com.rrajath.grove.ui.screens.settings.SettingsWidgetScreen
import com.rrajath.grove.ui.settings.FlareInsBackupScreen
import com.rrajath.grove.ui.settings.FlareInsSettingsScreen
import com.rrajath.grove.ui.screens.settings.LocalSettingsHighlight
import com.rrajath.grove.ui.theme.grove
import kotlinx.coroutines.launch

internal fun NavGraphBuilder.groveSettingsGraph(
    navController: androidx.navigation.NavHostController,
    settings: GroveSettings,
    viewModel: AppViewModel,
    notesSyncSettings: com.flareins.app.data.NotesSyncSettings,
    whatsNewHistory: List<com.rrajath.grove.whatsnew.ChangelogVersion>,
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
            settingsScreen(Routes.SETTINGS_NOTEBOOKS) {
                SettingsNotebooksScreen(
                    settings = settings,
                    onBack = { navController.popBackStack() },
                    onSetShowNotebookFileIcons = viewModel::setShowNotebookFileIcons,
                    onSetFlattenNotebookFolders = viewModel::setFlattenNotebookFolders,
                    onSetNotebookDisplayNameMode = viewModel::setNotebookDisplayNameMode,
                    onSetNotebookSortKey = viewModel::setNotebookSortKey,
                    onSetNotebookSortAscending = viewModel::setNotebookSortAscending,
                    onSetIgnoreList = viewModel::setIgnoreList,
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
            settingsScreen(Routes.SETTINGS_SYNC) {
                SettingsSyncScreen(
                    settings = settings,
                    onBack = { navController.popBackStack() },
                    onSetSyncMode = viewModel::setSyncMode,
                    onSetPeriodicMinutes = viewModel::setPeriodicSyncMinutes,
                    onOpenSyncLog = { navController.navigate(Routes.SYNC_LOG) },
                    onSetVaultUri = viewModel::setVaultTreeUri,
                )
            }
            settingsScreen(Routes.SETTINGS_NOTES) {
                SettingsNotesScreen(
                    settings = settings,
                    onBack = { navController.popBackStack() },
                    onSetTodoKeywords = viewModel::setTodoKeywords,
                    onSetDefaultPriority = viewModel::setDefaultPriority,
                    onSetNoteOpenMode = viewModel::setDefaultNoteOpenMode,
                    onSetReadModeFontSize = viewModel::setReadModeFontSize,
                    onSetEditModeFontSize = viewModel::setEditModeFontSize,
                    onSetShowPreface = viewModel::setShowPreface,
                    onSetShowPropertyDrawers = viewModel::setShowPropertyDrawers,
                    onSetAddId = viewModel::setAddIdToNewNotes,
                    onSetAddCreated = viewModel::setAddCreatedToNewNotes,
                    onSetNewNoteCursor = viewModel::setNewNoteCursor,
                    onSetAutoSaveNotes = viewModel::setAutoSaveNotes,
                    onSetCapitalizeHeadings = viewModel::setCapitalizeHeadings,
                    onSetHighlightCurrentLine = viewModel::setHighlightCurrentLine,
                    onSetShowLineNumbers = viewModel::setShowLineNumbers,
                    onSetAutoArchiveDoneItems = viewModel::setAutoArchiveDoneItems,
                    onOpenArchiveLocationPicker = viewModel::startArchiveLocationPick,
                    onSetOrgDateLocale = viewModel::setOrgDateLocale,
                )
                val locationPicker by viewModel.locationPicker.collectAsStateWithLifecycle()
                locationPicker?.let { picker ->
                    RefileSheet(
                        state = picker,
                        currentFileName = null,
                        currentDoc = null,
                        onPickNotebook = viewModel::locationPickNotebook,
                        onDrillInto = viewModel::locationDrillInto,
                        onBack = viewModel::locationBack,
                        onCancel = viewModel::locationCancel,
                        onConfirm = viewModel::locationConfirm,
                        onArchive = {},
                        onPickLastUsed = {},
                        onSelectSearchResult = viewModel::locationSelectSearchResult,
                        headerTitle = stringResource(R.string.settings_archive_picker_title),
                        confirmLabel = stringResource(R.string.settings_archive_picker_confirm),
                        onCreateFile = viewModel::locationCreateFile,
                    )
                }
            }
            settingsScreen(Routes.SETTINGS_AGENDA) {
                SettingsAgendaScreen(
                    settings = settings,
                    onBack = { navController.popBackStack() },
                    onSetAgendaSwipeLeftAction = viewModel::setAgendaSwipeLeftAction,
                    onSetAgendaSwipeRightAction = viewModel::setAgendaSwipeRightAction,
                    onSetAgendaDeadlineWarningDays = viewModel::setAgendaDeadlineWarningDays,
                    onSetWeekStart = viewModel::setWeekStart,
                )
            }
            settingsScreen(Routes.SETTINGS_CLOCKING) {
                SettingsClockingScreen(
                    settings = settings,
                    onBack = { navController.popBackStack() },
                    onSetClockInState = viewModel::setClockInState,
                    onSetClockOutState = viewModel::setClockOutState,
                    onSetClockOutWhenDone = viewModel::setClockOutWhenDone,
                    onSetDiscardZeroClocks = viewModel::setDiscardZeroClocks,
                    onSetClockNotification = viewModel::setClockNotification,
                    onSetClockCardPlacement = viewModel::setClockCardPlacement,
                )
            }
            settingsScreen(Routes.SETTINGS_WIDGET) {
                SettingsWidgetScreen(
                    settings = settings,
                    onBack = { navController.popBackStack() },
                    onSetAgendaWidgetTransparency = viewModel::setAgendaWidgetTransparency,
                    onSetAgendaWidgetDaysAhead = viewModel::setAgendaWidgetDaysAhead,
                    onSetAgendaWidgetShowFileName = viewModel::setAgendaWidgetShowFileName,
                    onSetAgendaWidgetShowTags = viewModel::setAgendaWidgetShowTags,
                    onSetAgendaWidgetShowPriority = viewModel::setAgendaWidgetShowPriority,
                    onSetAgendaWidgetFontSize = viewModel::setAgendaWidgetFontSize,
                    onOpenQuickAddTargetPicker = viewModel::startQuickAddTargetPick,
                )
                val locationPicker by viewModel.locationPicker.collectAsStateWithLifecycle()
                locationPicker?.let { picker ->
                    RefileSheet(
                        state = picker,
                        currentFileName = null,
                        currentDoc = null,
                        onPickNotebook = viewModel::locationPickNotebook,
                        onDrillInto = viewModel::locationDrillInto,
                        onBack = viewModel::locationBack,
                        onCancel = viewModel::locationCancel,
                        onConfirm = viewModel::locationConfirm,
                        onArchive = {},
                        onPickLastUsed = {},
                        onSelectSearchResult = viewModel::locationSelectSearchResult,
                        headerTitle = stringResource(R.string.settings_quick_add_picker_title),
                        confirmLabel = stringResource(R.string.settings_quick_add_picker_confirm_heading),
                        topLevelConfirmLabel = stringResource(R.string.settings_quick_add_picker_confirm_file),
                        onCreateFile = viewModel::locationCreateFile,
                    )
                }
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
            settingsScreen(Routes.SETTINGS_SHARING) {
                SettingsSharingScreen(
                    settings = settings,
                    onBack = { navController.popBackStack() },
                    onOpenShareTargetPicker = viewModel::startShareTargetPick,
                    onSetShareInsertPlacement = viewModel::setShareInsertPlacement,
                    onSetFetchSharedLinkTitles = viewModel::setFetchSharedLinkTitles,
                )
                val locationPicker by viewModel.locationPicker.collectAsStateWithLifecycle()
                locationPicker?.let { picker ->
                    RefileSheet(
                        state = picker,
                        currentFileName = null,
                        currentDoc = null,
                        onPickNotebook = viewModel::locationPickNotebook,
                        onDrillInto = viewModel::locationDrillInto,
                        onBack = viewModel::locationBack,
                        onCancel = viewModel::locationCancel,
                        onConfirm = viewModel::locationConfirm,
                        onArchive = {},
                        onPickLastUsed = {},
                        onSelectSearchResult = viewModel::locationSelectSearchResult,
                        headerTitle = stringResource(R.string.settings_share_picker_title),
                        confirmLabel = stringResource(R.string.settings_share_picker_confirm_heading),
                        topLevelConfirmLabel = stringResource(R.string.settings_share_picker_confirm_file),
                        onCreateFile = viewModel::locationCreateFile,
                    )
                }
            }
            settingsScreen(Routes.SETTINGS_ROAM) {
                SettingsRoamScreen(
                    settings = settings,
                    directories = viewModel.directories.collectAsStateWithLifecycle().value,
                    onBack = { navController.popBackStack() },
                    onSetRoamFeaturesEnabled = viewModel::setRoamFeaturesEnabled,
                    onSetRoamShowBacklinks = viewModel::setRoamShowBacklinks,
                    onSetRoamShowSuggestions = viewModel::setRoamShowSuggestions,
                    onSetRoamOpenWholeFile = viewModel::setRoamOpenWholeFile,
                    onSetDailiesDirectory = viewModel::setDailiesDirectory,
                    onSetDailiesFilenamePattern = viewModel::setDailiesFilenamePattern,
                    onSetDailiesHeaderTemplate = viewModel::setDailiesHeaderTemplate,
                )
            }

            screen(Routes.SETTINGS_VAULT_BACKUP) {
                FlareInsBackupScreen(onBack = { navController.popBackStack() })
            }
            settingsScreen(Routes.SETTINGS_BACKUP) {
                SettingsBackupScreen(
                    onBack = { navController.popBackStack() },
                    onExportSettings = viewModel::exportSettings,
                    onImportSettings = viewModel::importSettings,
                    pendingImport = viewModel.pendingImport.collectAsStateWithLifecycle().value,
                    onConfirmImport = { viewModel.confirmImport(it) },
                    onCancelImport = viewModel::cancelImport,
                    autoBackup = viewModel.autoBackup.collectAsStateWithLifecycle().value,
                    vaultTreeUri = settings.vaultTreeUri,
                    onSetAutoBackupEnabled = { viewModel.setAutoBackupEnabled(it) },
                    onAutoBackupFolderPicked = { viewModel.pickAutoBackupFolder(it) },
                    onRestoreAutoBackup = { viewModel.restoreAutoBackup() },
                    onAutoBackupGrantFailed = { viewModel.autoBackupGrantFailed() },
                    autoBackupConflict = viewModel.autoBackupConflict.collectAsStateWithLifecycle().value,
                    onRestoreExistingBackup = { viewModel.restoreExistingAutoBackup() },
                    onReplaceExistingBackup = { viewModel.replaceExistingAutoBackup() },
                    onCancelBackupConflict = { viewModel.cancelAutoBackupConflict() },
                )
                LaunchedEffect(Unit) { viewModel.refreshAutoBackupFile() }
            }
            screen(Routes.SETTINGS_BUG_REPORT) {
                SettingsBugReportScreen(onBack = { navController.popBackStack() })
            }
            screen(Routes.SETTINGS_TIPS) {
                SettingsTipsScreen(onBack = { navController.popBackStack() })
            }
            screen(Routes.SETTINGS_WHATS_NEW) {
                // Opening the screen counts as seeing what's new: stamp the build so the
                // launch-time WhatsNewDialog won't also fire for these same releases.
                LaunchedEffect(Unit) { viewModel.markWhatsNewSeen() }
                SettingsWhatsNewScreen(
                    versions = whatsNewHistory,
                    onBack = { navController.popBackStack() },
                )
            }
            screen(Routes.SETTINGS_DEVELOPER) {
                SettingsDeveloperScreen(
                    onBack = { navController.popBackStack() },
                    onResetNewBadges = viewModel::resetNewBadges,
                )
            }
            settingsScreen(Routes.SETTINGS_ATTACHMENTS) {
                SettingsAttachmentsScreen(
                    settings = settings,
                    onBack = { navController.popBackStack() },
                    onSetPhotoSize = viewModel::setAttachPhotoSize,
                    onSetImageWidth = viewModel::setAttachImageWidth,
                    onSetImageWidthPx = viewModel::setAttachImageWidthPx,
                    onSetAttachFolder = viewModel::setAttachFolder,
                    onSetAttachAutoTag = viewModel::setAttachAutoTag,
                )
                viewModel.attachFolderMove.collectAsStateWithLifecycle().value?.let { offer ->
                    AttachFolderMoveSheet(
                        from = offer.from,
                        to = offer.to,
                        found = offer.found,
                        moving = offer.moving,
                        onMove = viewModel::moveAttachFolder,
                        onKeep = viewModel::keepAttachFolder,
                    )
                }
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
