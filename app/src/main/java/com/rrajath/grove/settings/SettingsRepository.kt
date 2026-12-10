package com.rrajath.grove.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.rrajath.grove.coreorg.org.ClockOutPolicy
import com.rrajath.grove.coreorg.org.DateLocales
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.shareIn
import java.time.LocalTime
import com.rrajath.grove.coremodel.settings.AgendaGrouping
import com.rrajath.grove.coremodel.settings.AgendaStateFilter
import com.rrajath.grove.coremodel.settings.AgendaSwipeAction
import com.rrajath.grove.coremodel.settings.AttachAutoTag
import com.rrajath.grove.coremodel.settings.AttachFolder
import com.rrajath.grove.coremodel.settings.AttachImageWidth
import com.rrajath.grove.coremodel.settings.AttachPhotoSize
import com.rrajath.grove.coremodel.settings.ClockCardPlacement
import com.rrajath.grove.coremodel.settings.DateLocalePreference
import com.rrajath.grove.coremodel.settings.FontSizePreference
import com.rrajath.grove.coremodel.settings.GroveSettings
import com.rrajath.grove.coremodel.settings.NewNoteCursor
import com.rrajath.grove.coremodel.settings.NoteOpenMode
import com.rrajath.grove.coremodel.settings.OutlineToggle
import com.rrajath.grove.coremodel.settings.ReminderLeadTime
import com.rrajath.grove.coremodel.settings.SyncMode
import com.rrajath.grove.coremodel.settings.ThemeSelection
import com.rrajath.grove.coremodel.settings.WeekStart

private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(name = "settings")

class SettingsRepository(
    private val context: Context,
    private val scope: CoroutineScope,
    /**
     * The app's process-wide `settings` store by default. Tests pass their own
     * (`IsolatedPreferencesDataStore`): a coroutine leaked by one test can wedge
     * the shared store's write actor and hang every later edit in the JVM.
     */
    private val dataStore: DataStore<Preferences> = context.settingsDataStore,
) : com.rrajath.grove.taskeditor.port.TaskEditorSettings, com.rrajath.grove.settings.backup.AutoBackupStatusSink,
    com.rrajath.grove.agendafeature.host.AgendaSettings {

    private object Keys {
        /** Retired single-theme key: read only to migrate into [themeMode]/[lightTheme]/[darkTheme]. */
        val legacyTheme = stringPreferencesKey("theme")
        val themeMode = stringPreferencesKey("theme_mode")
        val lightTheme = stringPreferencesKey("theme_light")
        val darkTheme = stringPreferencesKey("theme_dark")
        val syncAppIconWithTheme = booleanPreferencesKey("sync_app_icon_with_theme")

        /**
         * Retired: the single app-wide font-size lever (scaled the whole Material
         * typography). Read only to seed [readModeFontSize] / [editModeFontSize] the
         * first time; every write purges it.
         */
        val legacyFontSize = stringPreferencesKey("font_size")
        val appFontSize = stringPreferencesKey("app_font_size")
        val readModeFontSize = stringPreferencesKey("read_mode_font_size")
        val editModeFontSize = stringPreferencesKey("edit_mode_font_size")
        val noteOpenMode = stringPreferencesKey("note_open_mode")
        val onboardingDone = booleanPreferencesKey("onboarding_done")
        val lastSeenChangelogBuild = intPreferencesKey("last_seen_changelog_build")
        val newBadgeBaseline = intPreferencesKey("new_badge_baseline")
        val seenNewFeatures = stringPreferencesKey("seen_new_features")
        val exactAlarmAccessLastKnown = booleanPreferencesKey("exact_alarm_access_last_known")
        val exactAlarmPromptHandled = booleanPreferencesKey("exact_alarm_prompt_handled")
        val clockNotificationPermissionAsked = booleanPreferencesKey("clock_notification_permission_asked")
        val clockNotificationsOffHintShown = booleanPreferencesKey("clock_notifications_off_hint_shown")
        val clockLiveUpdatesPromptShown = booleanPreferencesKey("clock_live_updates_prompt_shown")
        val providerWarningAckedUri = stringPreferencesKey("provider_warning_acked_uri")
        val providerBannerDismissedUri = stringPreferencesKey("provider_banner_dismissed_uri")
        val vaultTreeUri = stringPreferencesKey("vault_tree_uri")
        val autoBackupEnabled = booleanPreferencesKey("auto_backup_enabled")
        val autoBackupIntervalDays = intPreferencesKey("auto_backup_interval_days")
        val autoBackupTreeUri = stringPreferencesKey("auto_backup_tree_uri")
        val autoBackupLastSuccessAt = longPreferencesKey("auto_backup_last_success_at")
        val autoBackupLastError = booleanPreferencesKey("auto_backup_last_error")
        val autoBackupLastHash = stringPreferencesKey("auto_backup_last_hash")
        val syncMode = stringPreferencesKey("sync_mode")
        val periodicSyncMinutes = intPreferencesKey("periodic_sync_minutes")
        val todoKeywords = stringPreferencesKey("todo_keywords")
        val ignoreList = stringPreferencesKey("ignore_list")
        val ignoreListImportCheckDone = booleanPreferencesKey("ignore_list_import_check_done")
        val ignoreListImportedFromFile = booleanPreferencesKey("ignore_list_imported_from_file")
        val ignoreListLegacyFileEmpty = booleanPreferencesKey("ignore_list_legacy_file_empty")
        val defaultPriority = stringPreferencesKey("default_priority")
        val addIdToNewNotes = booleanPreferencesKey("add_id_to_new_notes")
        val addCreatedToNewNotes = booleanPreferencesKey("add_created_to_new_notes")
        val newNoteCursor = stringPreferencesKey("new_note_cursor")
        val autoSaveNotes = booleanPreferencesKey("auto_save_notes")
        val capitalizeHeadings = booleanPreferencesKey("capitalize_headings")
        val highlightCurrentLine = booleanPreferencesKey("highlight_current_line")
        val showLineNumbers = booleanPreferencesKey("show_line_numbers")
        val notebookModes = stringPreferencesKey("notebook_modes")

        /**
         * Retired: per-notebook glyph picks from before monogram icons. Kept only so
         * notebook-style writes can purge any value a pre-monogram install left behind.
         */
        val notebookIcons = stringPreferencesKey("notebook_icons")
        val showTagsInOutline = booleanPreferencesKey("show_tags_in_outline")
        val showTimestampsInOutline = booleanPreferencesKey("show_timestamps_in_outline")
        val showKeywordsInOutline = booleanPreferencesKey("show_keywords_in_outline")
        val showPreface = booleanPreferencesKey("show_preface")
        val showPropertyDrawers = booleanPreferencesKey("show_property_drawers")
        val lastRefileFile = stringPreferencesKey("last_refile_file")
        val lastRefileHeadingPath = stringPreferencesKey("last_refile_heading_path")
        val autoArchiveDoneItems = booleanPreferencesKey("auto_archive_done_items")
        val autoArchiveFile = stringPreferencesKey("auto_archive_file")
        val autoArchiveHeadingPath = stringPreferencesKey("auto_archive_heading_path")
        val clockOutWhenDone = booleanPreferencesKey("clock_out_when_done")
        val discardZeroClocks = booleanPreferencesKey("discard_zero_clocks")
        val clockNotification = booleanPreferencesKey("clock_notification")
        val clockInState = stringPreferencesKey("clock_in_state")
        val clockOutState = stringPreferencesKey("clock_out_state")
        /** Pre-placement "Show clock on Notebooks" toggle: read only to migrate it into [clockCardPlacement]. */
        val showClockOnNotebooks = booleanPreferencesKey("show_clock_on_notebooks")
        val clockCardPlacement = stringPreferencesKey("clock_card_placement")
        val remindersEnabled = booleanPreferencesKey("reminders_enabled")
        val morningBriefEnabled = booleanPreferencesKey("morning_brief_enabled")
        val notifyUntimedTasks = booleanPreferencesKey("notify_untimed_tasks")
        val defaultReminderTime = stringPreferencesKey("default_reminder_time")
        val reminderLeadTime = stringPreferencesKey("reminder_lead_time")
        val agendaSwipeLeftAction = stringPreferencesKey("agenda_swipe_left_action")
        val agendaSwipeRightAction = stringPreferencesKey("agenda_swipe_right_action")
        val agendaGroupingToday = stringPreferencesKey("agenda_grouping_today")
        val agendaGroupingUpcoming = stringPreferencesKey("agenda_grouping_upcoming")
        val agendaStateFilterToday = stringPreferencesKey("agenda_state_filter_today")
        val agendaStateFilterUpcoming = stringPreferencesKey("agenda_state_filter_upcoming")
        val agendaShowTags = booleanPreferencesKey("agenda_show_tags")
        val agendaShowFile = booleanPreferencesKey("agenda_show_file")
        val agendaShowTimestamps = booleanPreferencesKey("agenda_show_timestamps")
        val agendaDeadlineWarningDays = intPreferencesKey("agenda_deadline_warning_days")
        val weekStart = stringPreferencesKey("week_start")
        val orgDateLocale = stringPreferencesKey("org_date_locale")
        val uiDateLocale = stringPreferencesKey("ui_date_locale")
        val agendaWidgetTransparency = floatPreferencesKey("agenda_widget_transparency")
        val agendaWidgetDaysAhead = intPreferencesKey("agenda_widget_days_ahead")
        val agendaWidgetShowFileName = booleanPreferencesKey("agenda_widget_show_file_name")
        val agendaWidgetShowTags = booleanPreferencesKey("agenda_widget_show_tags")
        val agendaWidgetShowPriority = booleanPreferencesKey("agenda_widget_show_priority")
        val agendaWidgetFontSize = stringPreferencesKey("agenda_widget_font_size")
        val quickAddTargetFile = stringPreferencesKey("quick_add_target_file")
        val quickAddHeadingPath = stringPreferencesKey("quick_add_heading_path")
        val attachPhotoSize = stringPreferencesKey("attach_photo_size")
        val attachImageWidth = stringPreferencesKey("attach_image_width")
        val attachImageWidthPx = intPreferencesKey("attach_image_width_px")
        val attachFolder = stringPreferencesKey("attach_folder")
        val attachAutoTag = stringPreferencesKey("attach_auto_tag")
    }

    /**
     * Every write goes through here. DataStore runs the transform in the *caller's*
     * context (dispatcher + Job), on its single serial write actor, and the store
     * is a process-wide singleton. A caller on a dispatcher that stops running
     * with a write in flight would park that actor forever and hang every later
     * write in the process (seen in the Robolectric suite, where a finished test's
     * TestDispatcher is never advanced again). Hopping to [Dispatchers.IO] first
     * makes the captured caller context one that always runs.
     */
    private suspend fun editSettings(transform: suspend (MutablePreferences) -> Unit): Preferences =
        withContext(Dispatchers.IO) { dataStore.edit(transform) }

    /**
     * Shared, hot: one `GroveSettings` build per DataStore write, fanned out to all
     * ~40 collectors, instead of each collector re-running the (non-trivial) mapper.
     * `replay = 1` with no seed value preserves the "nothing until the first read"
     * semantics that [com.rrajath.grove.ui.AppViewModel] gates first load on.
     */
    override val settings: Flow<GroveSettings> = dataStore.data.map { toSettings(it) }
        .shareIn(scope, SharingStarted.Eagerly, replay = 1)

    /**
     * Straight from DataStore, so it reflects every edit that has returned. [settings]
     * replays through a shared collector that can lag an edit; use this for read-after-write.
     */
    override suspend fun current(): GroveSettings = toSettings(dataStore.data.first())

    private fun toSettings(prefs: Preferences): GroveSettings =
        GroveSettings(
            themeSelection = readThemeSelection(prefs),
            syncAppIconWithTheme = prefs[Keys.syncAppIconWithTheme] ?: false,
            appFontSize = FontSizePreference.fromStorage(prefs[Keys.appFontSize]),
            readModeFontSize = FontSizePreference.fromStorage(
                prefs[Keys.readModeFontSize] ?: prefs[Keys.legacyFontSize]
            ),
            editModeFontSize = FontSizePreference.fromStorage(
                prefs[Keys.editModeFontSize] ?: prefs[Keys.legacyFontSize]
            ),
            defaultNoteOpenMode = NoteOpenMode.fromStorage(prefs[Keys.noteOpenMode]),
            onboardingDone = prefs[Keys.onboardingDone] ?: false,
            lastSeenChangelogBuild = prefs[Keys.lastSeenChangelogBuild],
            newBadgeBaseline = prefs[Keys.newBadgeBaseline],
            seenNewFeatures = decodeStringSet(prefs[Keys.seenNewFeatures]),
            exactAlarmAccessLastKnown = prefs[Keys.exactAlarmAccessLastKnown],
            exactAlarmPromptHandled = prefs[Keys.exactAlarmPromptHandled] ?: false,
            clockNotificationPermissionAsked = prefs[Keys.clockNotificationPermissionAsked] ?: false,
            clockNotificationsOffHintShown = prefs[Keys.clockNotificationsOffHintShown] ?: false,
            clockLiveUpdatesPromptShown = prefs[Keys.clockLiveUpdatesPromptShown] ?: false,
            providerWarningAckedUri = prefs[Keys.providerWarningAckedUri],
            providerBannerDismissedUri = prefs[Keys.providerBannerDismissedUri],
            vaultTreeUri = prefs[Keys.vaultTreeUri],
            autoBackupEnabled = prefs[Keys.autoBackupEnabled] ?: false,
            autoBackupIntervalDays = prefs[Keys.autoBackupIntervalDays] ?: 7,
            autoBackupTreeUri = prefs[Keys.autoBackupTreeUri],
            autoBackupLastSuccessAt = prefs[Keys.autoBackupLastSuccessAt],
            autoBackupLastError = prefs[Keys.autoBackupLastError] ?: false,
            autoBackupLastHash = prefs[Keys.autoBackupLastHash],
            syncMode = SyncMode.fromStorage(prefs[Keys.syncMode]),
            periodicSyncMinutes = prefs[Keys.periodicSyncMinutes] ?: 30,
            todoKeywords = prefs[Keys.todoKeywords] ?: GroveSettings.DEFAULT_TODO_KEYWORDS,
            ignoreList = prefs[Keys.ignoreList] ?: "",
            ignoreListImportCheckDone = prefs[Keys.ignoreListImportCheckDone] ?: false,
            ignoreListImportedFromFile = prefs[Keys.ignoreListImportedFromFile] ?: false,
            ignoreListLegacyFileEmpty = prefs[Keys.ignoreListLegacyFileEmpty] ?: false,
            defaultPriority = prefs[Keys.defaultPriority]?.firstOrNull(),
            addIdToNewNotes = prefs[Keys.addIdToNewNotes] ?: false,
            addCreatedToNewNotes = prefs[Keys.addCreatedToNewNotes] ?: true,
            newNoteCursor = NewNoteCursor.fromStorage(prefs[Keys.newNoteCursor]),
            autoSaveNotes = prefs[Keys.autoSaveNotes] ?: true,
            capitalizeHeadings = prefs[Keys.capitalizeHeadings] ?: true,
            highlightCurrentLine = prefs[Keys.highlightCurrentLine] ?: true,
            showLineNumbers = prefs[Keys.showLineNumbers] ?: false,
            notebookModes = decodeModes(prefs[Keys.notebookModes]),
            showTagsInOutline = prefs[Keys.showTagsInOutline] ?: true,
            showTimestampsInOutline = prefs[Keys.showTimestampsInOutline] ?: true,
            showKeywordsInOutline = prefs[Keys.showKeywordsInOutline] ?: true,
            showPreface = prefs[Keys.showPreface] ?: true,
            showPropertyDrawers = prefs[Keys.showPropertyDrawers] ?: true,
            lastRefileFile = prefs[Keys.lastRefileFile],
            lastRefileHeadingPath = prefs[Keys.lastRefileHeadingPath] ?: "",
            autoArchiveDoneItems = prefs[Keys.autoArchiveDoneItems] ?: false,
            autoArchiveFile = prefs[Keys.autoArchiveFile],
            autoArchiveHeadingPath = prefs[Keys.autoArchiveHeadingPath] ?: "",
            clockOutWhenDone = prefs[Keys.clockOutWhenDone] ?: true,
            discardZeroClocks = prefs[Keys.discardZeroClocks] ?: true,
            clockNotification = prefs[Keys.clockNotification] ?: true,
            clockInState = prefs[Keys.clockInState],
            clockOutState = prefs[Keys.clockOutState],
            clockCardPlacement = ClockCardPlacement.fromStorage(prefs[Keys.clockCardPlacement], prefs[Keys.showClockOnNotebooks]),
            remindersEnabled = prefs[Keys.remindersEnabled] ?: true,
            morningBriefEnabled = prefs[Keys.morningBriefEnabled] ?: true,
            notifyUntimedTasks = prefs[Keys.notifyUntimedTasks] ?: false,
            defaultReminderTime = decodeTime(prefs[Keys.defaultReminderTime]),
            reminderLeadTime = ReminderLeadTime.fromStorage(prefs[Keys.reminderLeadTime]),
            agendaSwipeLeftAction = AgendaSwipeAction.fromStorage(
                prefs[Keys.agendaSwipeLeftAction], AgendaSwipeAction.MARK_DONE
            ),
            agendaSwipeRightAction = AgendaSwipeAction.fromStorage(
                prefs[Keys.agendaSwipeRightAction], AgendaSwipeAction.SET_SCHEDULED
            ),
            agendaGroupingToday = AgendaGrouping.fromStorage(prefs[Keys.agendaGroupingToday]),
            agendaGroupingUpcoming = AgendaGrouping.fromStorage(prefs[Keys.agendaGroupingUpcoming]),
            agendaStateFilterToday = AgendaStateFilter.fromStorage(prefs[Keys.agendaStateFilterToday]),
            agendaStateFilterUpcoming = AgendaStateFilter.fromStorage(prefs[Keys.agendaStateFilterUpcoming]),
            agendaShowTags = prefs[Keys.agendaShowTags] ?: true,
            agendaShowFile = prefs[Keys.agendaShowFile] ?: false,
            agendaShowTimestamps = prefs[Keys.agendaShowTimestamps] ?: false,
            agendaDeadlineWarningDays = prefs[Keys.agendaDeadlineWarningDays]
                ?: GroveSettings.DEFAULT_AGENDA_DEADLINE_WARNING_DAYS,
            weekStart = WeekStart.fromStorage(prefs[Keys.weekStart]),
            orgDateLocale = DateLocalePreference.fromStorage(prefs[Keys.orgDateLocale]),
            uiDateLocale = DateLocalePreference.fromStorage(prefs[Keys.uiDateLocale]),
            agendaWidgetTransparency = prefs[Keys.agendaWidgetTransparency] ?: 0f,
            agendaWidgetDaysAhead = prefs[Keys.agendaWidgetDaysAhead] ?: GroveSettings.DEFAULT_AGENDA_WIDGET_DAYS_AHEAD,
            agendaWidgetShowFileName = prefs[Keys.agendaWidgetShowFileName] ?: false,
            agendaWidgetShowTags = prefs[Keys.agendaWidgetShowTags] ?: true,
            agendaWidgetShowPriority = prefs[Keys.agendaWidgetShowPriority] ?: true,
            agendaWidgetFontSize = FontSizePreference.fromStorage(prefs[Keys.agendaWidgetFontSize]),
            quickAddTargetFile = prefs[Keys.quickAddTargetFile],
            quickAddHeadingPath = prefs[Keys.quickAddHeadingPath] ?: "",
            attachPhotoSize = AttachPhotoSize.fromStorage(prefs[Keys.attachPhotoSize]),
            attachImageWidth = AttachImageWidth.fromStorage(prefs[Keys.attachImageWidth]),
            attachImageWidthPx = AttachImageWidth.clampPx(prefs[Keys.attachImageWidthPx] ?: AttachImageWidth.DEFAULT_PX),
            attachFolder = AttachFolder.sanitize(prefs[Keys.attachFolder]),
            attachAutoTag = AttachAutoTag.sanitize(prefs[Keys.attachAutoTag]),
        )

    /** `;`-joined directory paths; `;` can't appear in a path, `/` is the separator. */
    private fun decodeFolderSet(raw: String?): Set<String> =
        raw?.split(';')?.filter { it.isNotEmpty() }?.toSet() ?: emptySet()

    /** `;`-joined token set (feature ids); tokens never contain `;`. */
    private fun decodeStringSet(raw: String?): Set<String> =
        raw?.split(';')?.filter { it.isNotEmpty() }?.toSet() ?: emptySet()

    private fun decodeTime(raw: String?): LocalTime =
        raw?.let { runCatching { LocalTime.parse(it) }.getOrNull() } ?: GroveSettings.DEFAULT_REMINDER_TIME

    private fun encodeTime(time: LocalTime): String = time.toString()

    private fun decodeModes(raw: String?): Map<String, String> =
        raw?.split(';')
            ?.mapNotNull { entry ->
                val eq = entry.lastIndexOf('=')
                if (eq <= 0) null else entry.substring(0, eq) to entry.substring(eq + 1)
            }
            ?.toMap()
            ?: emptyMap()

    private fun encodeModes(map: Map<String, String>): String =
        map.entries.joinToString(";") { "${it.key}=${it.value}" }

    /**
     * Bulk-write an imported settings document in one transaction. Leaves the
     * device-specific vault URI and onboarding flag alone: those don't travel
     * with an export (see [SettingsSerialization]).
     */
    suspend fun applyImported(s: GroveSettings) {
        editSettings { p ->
            writeThemeSelection(p, s.themeSelection)
            p[Keys.syncAppIconWithTheme] = s.syncAppIconWithTheme
            p[Keys.appFontSize] = s.appFontSize.storageKey
            p[Keys.readModeFontSize] = s.readModeFontSize.storageKey
            p[Keys.editModeFontSize] = s.editModeFontSize.storageKey
            p.remove(Keys.legacyFontSize)
            p[Keys.noteOpenMode] = s.defaultNoteOpenMode.storageKey
            p[Keys.syncMode] = s.syncMode.storageKey
            p[Keys.periodicSyncMinutes] = s.periodicSyncMinutes
            p[Keys.todoKeywords] = s.todoKeywords
            p[Keys.ignoreList] = s.ignoreList
            if (s.defaultPriority == null) p.remove(Keys.defaultPriority)
            else p[Keys.defaultPriority] = s.defaultPriority.toString()
            p[Keys.addIdToNewNotes] = s.addIdToNewNotes
            p[Keys.addCreatedToNewNotes] = s.addCreatedToNewNotes
            p[Keys.newNoteCursor] = s.newNoteCursor.storageKey
            p[Keys.autoSaveNotes] = s.autoSaveNotes
            p[Keys.capitalizeHeadings] = s.capitalizeHeadings
            p[Keys.highlightCurrentLine] = s.highlightCurrentLine
            p[Keys.showLineNumbers] = s.showLineNumbers
            p[Keys.notebookModes] = encodeModes(s.notebookModes)
            p.remove(Keys.notebookIcons)
            p[Keys.showTagsInOutline] = s.showTagsInOutline
            p[Keys.showTimestampsInOutline] = s.showTimestampsInOutline
            p[Keys.showKeywordsInOutline] = s.showKeywordsInOutline
            p[Keys.showPreface] = s.showPreface
            p[Keys.showPropertyDrawers] = s.showPropertyDrawers
            p[Keys.remindersEnabled] = s.remindersEnabled
            p[Keys.morningBriefEnabled] = s.morningBriefEnabled
            p[Keys.notifyUntimedTasks] = s.notifyUntimedTasks
            p[Keys.defaultReminderTime] = encodeTime(s.defaultReminderTime)
            p[Keys.reminderLeadTime] = s.reminderLeadTime.storageKey
            p[Keys.agendaSwipeLeftAction] = s.agendaSwipeLeftAction.storageKey
            p[Keys.agendaSwipeRightAction] = s.agendaSwipeRightAction.storageKey
            p[Keys.agendaGroupingToday] = s.agendaGroupingToday.storageKey
            p[Keys.agendaGroupingUpcoming] = s.agendaGroupingUpcoming.storageKey
            p[Keys.agendaStateFilterToday] = s.agendaStateFilterToday.storageKey
            p[Keys.agendaStateFilterUpcoming] = s.agendaStateFilterUpcoming.storageKey
            p[Keys.agendaShowTags] = s.agendaShowTags
            p[Keys.agendaShowFile] = s.agendaShowFile
            p[Keys.agendaShowTimestamps] = s.agendaShowTimestamps
            p[Keys.agendaDeadlineWarningDays] = s.agendaDeadlineWarningDays
            p[Keys.weekStart] = s.weekStart.storageKey
            p[Keys.orgDateLocale] = s.orgDateLocale.storageKey
            p[Keys.uiDateLocale] = s.uiDateLocale.storageKey
            DateLocales.orgOverride = s.orgDateLocale.toLocaleOverride()
            DateLocales.uiOverride = s.uiDateLocale.toLocaleOverride()
            p[Keys.agendaWidgetTransparency] = s.agendaWidgetTransparency
            p[Keys.agendaWidgetDaysAhead] = s.agendaWidgetDaysAhead
            p[Keys.agendaWidgetShowFileName] = s.agendaWidgetShowFileName
            p[Keys.agendaWidgetShowTags] = s.agendaWidgetShowTags
            p[Keys.agendaWidgetShowPriority] = s.agendaWidgetShowPriority
            p[Keys.agendaWidgetFontSize] = s.agendaWidgetFontSize.storageKey
            s.quickAddTargetFile?.let { p[Keys.quickAddTargetFile] = it } ?: p.remove(Keys.quickAddTargetFile)
            p[Keys.quickAddHeadingPath] = s.quickAddHeadingPath
            p[Keys.autoArchiveDoneItems] = s.autoArchiveDoneItems
            s.autoArchiveFile?.let { p[Keys.autoArchiveFile] = it } ?: p.remove(Keys.autoArchiveFile)
            p[Keys.autoArchiveHeadingPath] = s.autoArchiveHeadingPath
            p[Keys.clockOutWhenDone] = s.clockOutWhenDone
            p[Keys.discardZeroClocks] = s.discardZeroClocks
            p[Keys.clockNotification] = s.clockNotification
            s.clockInState?.let { p[Keys.clockInState] = it } ?: p.remove(Keys.clockInState)
            s.clockOutState?.let { p[Keys.clockOutState] = it } ?: p.remove(Keys.clockOutState)
            p[Keys.clockCardPlacement] = s.clockCardPlacement.storageKey
            p.remove(Keys.showClockOnNotebooks)
            s.lastRefileFile?.let { p[Keys.lastRefileFile] = it } ?: p.remove(Keys.lastRefileFile)
            p[Keys.lastRefileHeadingPath] = s.lastRefileHeadingPath
            p[Keys.attachPhotoSize] = s.attachPhotoSize.storageKey
            p[Keys.attachImageWidth] = s.attachImageWidth.storageKey
            p[Keys.attachImageWidthPx] = AttachImageWidth.clampPx(s.attachImageWidthPx)
            p[Keys.attachFolder] = AttachFolder.sanitize(s.attachFolder)
            p[Keys.attachAutoTag] = AttachAutoTag.sanitize(s.attachAutoTag)
        }
    }

    /**
     * Always writes all three theme keys: a migrated install has none of them
     * yet, and writing one slot alone would leave the legacy key in charge.
     */
    suspend fun updateThemeSelection(transform: (ThemeSelection) -> ThemeSelection) {
        editSettings { writeThemeSelection(it, transform(readThemeSelection(it))) }
    }

    private fun readThemeSelection(prefs: Preferences): ThemeSelection =
        ThemeSelection.fromStorage(
            mode = prefs[Keys.themeMode],
            light = prefs[Keys.lightTheme],
            dark = prefs[Keys.darkTheme],
            legacyTheme = prefs[Keys.legacyTheme],
            onboardingDone = prefs[Keys.onboardingDone] ?: false,
        )

    private fun writeThemeSelection(p: MutablePreferences, selection: ThemeSelection) {
        val s = selection.sanitized()
        p[Keys.themeMode] = s.mode.storageKey
        p[Keys.lightTheme] = s.light.storageKey
        p[Keys.darkTheme] = s.dark.storageKey
        // Keys.legacyTheme is left as-is: themeMode wins once present, and a
        // downgraded install still finds the theme it last had.
    }

    suspend fun setSyncAppIconWithTheme(enabled: Boolean) {
        editSettings { it[Keys.syncAppIconWithTheme] = enabled }
    }

    suspend fun setAppFontSize(fontSize: FontSizePreference) {
        editSettings { it[Keys.appFontSize] = fontSize.storageKey }
    }

    suspend fun setDefaultNoteOpenMode(mode: NoteOpenMode) {
        editSettings { it[Keys.noteOpenMode] = mode.storageKey }
    }

    /**
     * [seenChangelogBuild], when given, is stamped in the *same* transaction as
     * [onboardingDone]. Onboarding completion is the one moment we want both flags
     * to flip together: the What's New check keys off `onboardingDone` becoming
     * true, and a fresh install has nothing "new" to report, so writing them
     * separately leaves a window where the check sees `onboardingDone == true` but
     * `lastSeenChangelogBuild == null` and wrongly pops the modal.
     */
    suspend fun setOnboardingDone(done: Boolean, seenChangelogBuild: Int? = null) {
        editSettings {
            // Pin the fresh-install default before flipping the flag: an unset
            // theme on an onboarded install reads as the legacy default instead.
            if (done && it[Keys.themeMode] == null && it[Keys.legacyTheme] == null) {
                writeThemeSelection(it, ThemeSelection.defaultFor(onboardingDone = false))
            }
            it[Keys.onboardingDone] = done
            if (seenChangelogBuild != null) it[Keys.lastSeenChangelogBuild] = seenChangelogBuild
        }
    }

    suspend fun setLastSeenChangelogBuild(build: Int) {
        editSettings { it[Keys.lastSeenChangelogBuild] = build }
    }

    suspend fun setExactAlarmAccessLastKnown(granted: Boolean) {
        editSettings { it[Keys.exactAlarmAccessLastKnown] = granted }
    }

    suspend fun markExactAlarmPromptHandled() {
        editSettings { it[Keys.exactAlarmPromptHandled] = true }
    }

    suspend fun markClockNotificationPermissionAsked() {
        editSettings { it[Keys.clockNotificationPermissionAsked] = true }
    }

    suspend fun markClockNotificationsOffHintShown() {
        editSettings { it[Keys.clockNotificationsOffHintShown] = true }
    }

    suspend fun markClockLiveUpdatesPromptShown() {
        editSettings { it[Keys.clockLiveUpdatesPromptShown] = true }
    }

    /**
     * Seed [GroveSettings.newBadgeBaseline] the first time the "NEW" badge framework
     * runs, then never touch it again. A fresh install has already stamped
     * [Keys.lastSeenChangelogBuild] with [currentBuild] during onboarding, so the
     * baseline lands on the current build and nothing is badged; an updating install
     * carries its older last-seen build, so features newer than that show a badge.
     * (A rare pre-[Keys.lastSeenChangelogBuild] install seeds to [currentBuild] and
     * misses this one release's badges — the same tradeoff the What's New check makes.)
     */
    suspend fun ensureNewBadgeBaseline(currentBuild: Int) {
        editSettings { prefs ->
            if (prefs[Keys.newBadgeBaseline] == null) {
                prefs[Keys.newBadgeBaseline] = prefs[Keys.lastSeenChangelogBuild] ?: currentBuild
            }
        }
    }

    /** Retire the badges for [ids] — the user has reached those features. */
    suspend fun markNewFeaturesSeen(ids: Collection<String>) {
        if (ids.isEmpty()) return
        editSettings { prefs ->
            val merged = decodeStringSet(prefs[Keys.seenNewFeatures]) + ids
            prefs[Keys.seenNewFeatures] = merged.joinToString(";")
        }
    }

    suspend fun setVaultTreeUri(uri: String) {
        editSettings { it[Keys.vaultTreeUri] = uri }
    }

    suspend fun clearVaultTreeUri() {
        editSettings { it.remove(Keys.vaultTreeUri) }
    }

    suspend fun setAutoBackupEnabled(enabled: Boolean) {
        editSettings { it[Keys.autoBackupEnabled] = enabled }
    }

    suspend fun setAutoBackupIntervalDays(days: Int) {
        editSettings { it[Keys.autoBackupIntervalDays] = days.coerceIn(1, 90) }
    }

    /**
     * Point the automatic backup at [uri]. A different folder has never been written,
     * so the status and last-write hash reset: the next write is never skipped as unchanged.
     */
    suspend fun setAutoBackupTreeUri(uri: String?) {
        editSettings { prefs ->
            if (prefs[Keys.autoBackupTreeUri] == uri) return@editSettings
            if (uri == null) prefs.remove(Keys.autoBackupTreeUri) else prefs[Keys.autoBackupTreeUri] = uri
            prefs.remove(Keys.autoBackupLastSuccessAt)
            prefs.remove(Keys.autoBackupLastHash)
            prefs[Keys.autoBackupLastError] = false
        }
    }

    override suspend fun recordAutoBackupSuccess(treeUri: String, at: Long, hash: String) {
        editSettings { prefs ->
            // A write that finished after the user switched folders isn't this folder's status.
            if (prefs[Keys.autoBackupTreeUri] != treeUri) return@editSettings
            prefs[Keys.autoBackupLastSuccessAt] = at
            prefs[Keys.autoBackupLastHash] = hash
            prefs[Keys.autoBackupLastError] = false
        }
    }

    /** A failed write: show the error and forget the hash so the next attempt isn't skipped. */
    override suspend fun recordAutoBackupFailure(treeUri: String) {
        editSettings { prefs ->
            if (prefs[Keys.autoBackupTreeUri] != treeUri) return@editSettings
            prefs[Keys.autoBackupLastError] = true
            prefs.remove(Keys.autoBackupLastHash)
        }
    }

    suspend fun ackProviderWarning(uri: String) {
        editSettings { it[Keys.providerWarningAckedUri] = uri }
    }

    suspend fun dismissProviderBanner(uri: String) {
        editSettings { it[Keys.providerBannerDismissedUri] = uri }
    }

    suspend fun setTodoKeywords(config: String) {
        editSettings { it[Keys.todoKeywords] = config }
    }

    suspend fun setIgnoreList(value: String) {
        editSettings { it[Keys.ignoreList] = value }
    }

    suspend fun markIgnoreListImportCheckDone() {
        editSettings { it[Keys.ignoreListImportCheckDone] = true }
    }

    suspend fun setIgnoreListImportedFromFile(value: Boolean) {
        editSettings { it[Keys.ignoreListImportedFromFile] = value }
    }

    suspend fun setIgnoreListLegacyFileEmpty(value: Boolean) {
        editSettings { it[Keys.ignoreListLegacyFileEmpty] = value }
    }

    suspend fun setDefaultPriority(priority: Char?) {
        editSettings {
            if (priority == null) it.remove(Keys.defaultPriority)
            else it[Keys.defaultPriority] = priority.toString()
        }
    }

    suspend fun setAddIdToNewNotes(enabled: Boolean) {
        editSettings { it[Keys.addIdToNewNotes] = enabled }
    }

    suspend fun setAddCreatedToNewNotes(enabled: Boolean) {
        editSettings { it[Keys.addCreatedToNewNotes] = enabled }
    }

    suspend fun setOutlineToggle(key: OutlineToggle, enabled: Boolean) {
        editSettings {
            it[
                when (key) {
                    OutlineToggle.TAGS -> Keys.showTagsInOutline
                    OutlineToggle.TIMESTAMPS -> Keys.showTimestampsInOutline
                    OutlineToggle.KEYWORDS -> Keys.showKeywordsInOutline
                }
            ] = enabled
        }
    }

    suspend fun setShowPreface(enabled: Boolean) {
        editSettings { it[Keys.showPreface] = enabled }
    }

    suspend fun setShowPropertyDrawers(enabled: Boolean) {
        editSettings { it[Keys.showPropertyDrawers] = enabled }
    }

    suspend fun setRemindersEnabled(enabled: Boolean) {
        editSettings { it[Keys.remindersEnabled] = enabled }
    }

    suspend fun setMorningBriefEnabled(enabled: Boolean) {
        editSettings { it[Keys.morningBriefEnabled] = enabled }
    }

    suspend fun setNotifyUntimedTasks(enabled: Boolean) {
        editSettings { it[Keys.notifyUntimedTasks] = enabled }
    }

    suspend fun setDefaultReminderTime(time: LocalTime) {
        editSettings { it[Keys.defaultReminderTime] = encodeTime(time) }
    }

    suspend fun setReminderLeadTime(leadTime: ReminderLeadTime) {
        editSettings { it[Keys.reminderLeadTime] = leadTime.storageKey }
    }

    suspend fun setAgendaSwipeLeftAction(action: AgendaSwipeAction) {
        editSettings { it[Keys.agendaSwipeLeftAction] = action.storageKey }
    }

    suspend fun setAgendaSwipeRightAction(action: AgendaSwipeAction) {
        editSettings { it[Keys.agendaSwipeRightAction] = action.storageKey }
    }

    override suspend fun setAgendaGroupingToday(grouping: AgendaGrouping) {
        editSettings { it[Keys.agendaGroupingToday] = grouping.storageKey }
    }

    override suspend fun setAgendaGroupingUpcoming(grouping: AgendaGrouping) {
        editSettings { it[Keys.agendaGroupingUpcoming] = grouping.storageKey }
    }

    override suspend fun setAgendaStateFilterToday(filter: AgendaStateFilter) {
        editSettings { it[Keys.agendaStateFilterToday] = filter.storageKey }
    }

    override suspend fun setAgendaStateFilterUpcoming(filter: AgendaStateFilter) {
        editSettings { it[Keys.agendaStateFilterUpcoming] = filter.storageKey }
    }

    override suspend fun setAgendaShowTags(show: Boolean) {
        editSettings { it[Keys.agendaShowTags] = show }
    }

    override suspend fun setAgendaShowFile(show: Boolean) {
        editSettings { it[Keys.agendaShowFile] = show }
    }

    override suspend fun setAgendaShowTimestamps(show: Boolean) {
        editSettings { it[Keys.agendaShowTimestamps] = show }
    }

    suspend fun setAgendaDeadlineWarningDays(days: Int) {
        editSettings {
            it[Keys.agendaDeadlineWarningDays] = days.coerceIn(0, GroveSettings.MAX_AGENDA_DEADLINE_WARNING_DAYS)
        }
    }

    suspend fun setWeekStart(weekStart: WeekStart) {
        editSettings { it[Keys.weekStart] = weekStart.storageKey }
    }

    suspend fun setOrgDateLocale(locale: DateLocalePreference) {
        DateLocales.orgOverride = locale.toLocaleOverride()
        editSettings { it[Keys.orgDateLocale] = locale.storageKey }
    }

    suspend fun setUiDateLocale(locale: DateLocalePreference) {
        DateLocales.uiOverride = locale.toLocaleOverride()
        editSettings { it[Keys.uiDateLocale] = locale.storageKey }
    }

    suspend fun setQuickAddTarget(fileName: String, headingPath: List<String>) {
        editSettings { prefs ->
            prefs[Keys.quickAddTargetFile] = fileName
            prefs[Keys.quickAddHeadingPath] = headingPath.joinToString("/")
        }
    }

    override suspend fun setLastRefileTarget(fileName: String, headingPath: List<String>) {
        editSettings { prefs ->
            prefs[Keys.lastRefileFile] = fileName
            prefs[Keys.lastRefileHeadingPath] = headingPath.joinToString("/")
        }
    }

    suspend fun setAttachPhotoSize(size: AttachPhotoSize) {
        dataStore.edit { it[Keys.attachPhotoSize] = size.storageKey }
    }

    suspend fun setAttachImageWidth(mode: AttachImageWidth) {
        dataStore.edit { it[Keys.attachImageWidth] = mode.storageKey }
    }

    suspend fun setAttachImageWidthPx(px: Int) {
        dataStore.edit { it[Keys.attachImageWidthPx] = AttachImageWidth.clampPx(px) }
    }

    /** Stores [folder] normalized; an invalid value is ignored (the dialog validates first). */
    suspend fun setAttachFolder(folder: String) {
        val normalized = AttachFolder.normalize(folder) ?: return
        dataStore.edit { it[Keys.attachFolder] = normalized }
    }

    /** Stores [tag] trimmed (empty for no tag); an invalid value is ignored (the dialog validates first). */
    suspend fun setAttachAutoTag(tag: String) {
        val normalized = AttachAutoTag.normalize(tag) ?: return
        dataStore.edit { it[Keys.attachAutoTag] = normalized }
    }


}
