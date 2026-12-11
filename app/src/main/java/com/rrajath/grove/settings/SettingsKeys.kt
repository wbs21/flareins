package com.rrajath.grove.settings

import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey

/**
 * Every DataStore key [SettingsRepository] reads or writes. Split out so the
 * repository file stays about behaviour; retired keys are documented next to
 * the slot they migrate into.
 */
internal object SettingsKeys {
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
    val autoBackupRetentionCount = intPreferencesKey("auto_backup_retention_count")
    val autoBackupFullIntervalDays = intPreferencesKey("auto_backup_full_interval_days")
    val autoBackupFullRetentionCount = intPreferencesKey("auto_backup_full_retention_count")
    val autoBackupLastFullAt = longPreferencesKey("auto_backup_last_full_at")
    val autoBackupTreeUri = stringPreferencesKey("auto_backup_tree_uri")
    val autoBackupLastSuccessAt = longPreferencesKey("auto_backup_last_success_at")
    val autoBackupLastError = booleanPreferencesKey("auto_backup_last_error")
    val autoBackupLastErrorMessage = stringPreferencesKey("auto_backup_last_error_message")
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
