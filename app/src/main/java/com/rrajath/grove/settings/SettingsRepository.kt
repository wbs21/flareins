package com.rrajath.grove.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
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
            syncAppIconWithTheme = prefs[SettingsKeys.syncAppIconWithTheme] ?: false,
            appFontSize = FontSizePreference.fromStorage(prefs[SettingsKeys.appFontSize]),
            readModeFontSize = FontSizePreference.fromStorage(
                prefs[SettingsKeys.readModeFontSize] ?: prefs[SettingsKeys.legacyFontSize]
            ),
            editModeFontSize = FontSizePreference.fromStorage(
                prefs[SettingsKeys.editModeFontSize] ?: prefs[SettingsKeys.legacyFontSize]
            ),
            defaultNoteOpenMode = NoteOpenMode.fromStorage(prefs[SettingsKeys.noteOpenMode]),
            onboardingDone = prefs[SettingsKeys.onboardingDone] ?: false,
            lastSeenChangelogBuild = prefs[SettingsKeys.lastSeenChangelogBuild],
            newBadgeBaseline = prefs[SettingsKeys.newBadgeBaseline],
            seenNewFeatures = decodeStringSet(prefs[SettingsKeys.seenNewFeatures]),
            exactAlarmAccessLastKnown = prefs[SettingsKeys.exactAlarmAccessLastKnown],
            exactAlarmPromptHandled = prefs[SettingsKeys.exactAlarmPromptHandled] ?: false,
            clockNotificationPermissionAsked = prefs[SettingsKeys.clockNotificationPermissionAsked] ?: false,
            clockNotificationsOffHintShown = prefs[SettingsKeys.clockNotificationsOffHintShown] ?: false,
            clockLiveUpdatesPromptShown = prefs[SettingsKeys.clockLiveUpdatesPromptShown] ?: false,
            providerWarningAckedUri = prefs[SettingsKeys.providerWarningAckedUri],
            providerBannerDismissedUri = prefs[SettingsKeys.providerBannerDismissedUri],
            vaultTreeUri = prefs[SettingsKeys.vaultTreeUri],
            autoBackupEnabled = prefs[SettingsKeys.autoBackupEnabled] ?: false,
            autoBackupIntervalDays = prefs[SettingsKeys.autoBackupIntervalDays] ?: 1,
            autoBackupRetentionCount = (prefs[SettingsKeys.autoBackupRetentionCount] ?: 60).coerceIn(1, 100),
            autoBackupFullIntervalDays = (prefs[SettingsKeys.autoBackupFullIntervalDays] ?: 30).coerceIn(1, 365),
            autoBackupFullRetentionCount = (prefs[SettingsKeys.autoBackupFullRetentionCount] ?: 10).coerceIn(1, 100),
            autoBackupLastFullAt = prefs[SettingsKeys.autoBackupLastFullAt],
            autoBackupTreeUri = prefs[SettingsKeys.autoBackupTreeUri],
            autoBackupLastSuccessAt = prefs[SettingsKeys.autoBackupLastSuccessAt],
            autoBackupLastError = prefs[SettingsKeys.autoBackupLastError] ?: false,
            autoBackupLastErrorMessage = prefs[SettingsKeys.autoBackupLastErrorMessage],
            autoBackupLastHash = prefs[SettingsKeys.autoBackupLastHash],
            syncMode = SyncMode.fromStorage(prefs[SettingsKeys.syncMode]),
            periodicSyncMinutes = prefs[SettingsKeys.periodicSyncMinutes] ?: 30,
            todoKeywords = prefs[SettingsKeys.todoKeywords] ?: GroveSettings.DEFAULT_TODO_KEYWORDS,
            ignoreList = prefs[SettingsKeys.ignoreList] ?: "",
            ignoreListImportCheckDone = prefs[SettingsKeys.ignoreListImportCheckDone] ?: false,
            ignoreListImportedFromFile = prefs[SettingsKeys.ignoreListImportedFromFile] ?: false,
            ignoreListLegacyFileEmpty = prefs[SettingsKeys.ignoreListLegacyFileEmpty] ?: false,
            defaultPriority = prefs[SettingsKeys.defaultPriority]?.firstOrNull(),
            addIdToNewNotes = prefs[SettingsKeys.addIdToNewNotes] ?: false,
            addCreatedToNewNotes = prefs[SettingsKeys.addCreatedToNewNotes] ?: true,
            newNoteCursor = NewNoteCursor.fromStorage(prefs[SettingsKeys.newNoteCursor]),
            autoSaveNotes = prefs[SettingsKeys.autoSaveNotes] ?: true,
            capitalizeHeadings = prefs[SettingsKeys.capitalizeHeadings] ?: true,
            highlightCurrentLine = prefs[SettingsKeys.highlightCurrentLine] ?: true,
            showLineNumbers = prefs[SettingsKeys.showLineNumbers] ?: false,
            notebookModes = decodeModes(prefs[SettingsKeys.notebookModes]),
            showTagsInOutline = prefs[SettingsKeys.showTagsInOutline] ?: true,
            showTimestampsInOutline = prefs[SettingsKeys.showTimestampsInOutline] ?: true,
            showKeywordsInOutline = prefs[SettingsKeys.showKeywordsInOutline] ?: true,
            showPreface = prefs[SettingsKeys.showPreface] ?: true,
            showPropertyDrawers = prefs[SettingsKeys.showPropertyDrawers] ?: true,
            lastRefileFile = prefs[SettingsKeys.lastRefileFile],
            lastRefileHeadingPath = prefs[SettingsKeys.lastRefileHeadingPath] ?: "",
            autoArchiveDoneItems = prefs[SettingsKeys.autoArchiveDoneItems] ?: false,
            autoArchiveFile = prefs[SettingsKeys.autoArchiveFile],
            autoArchiveHeadingPath = prefs[SettingsKeys.autoArchiveHeadingPath] ?: "",
            clockOutWhenDone = prefs[SettingsKeys.clockOutWhenDone] ?: true,
            discardZeroClocks = prefs[SettingsKeys.discardZeroClocks] ?: true,
            clockNotification = prefs[SettingsKeys.clockNotification] ?: true,
            clockInState = prefs[SettingsKeys.clockInState],
            clockOutState = prefs[SettingsKeys.clockOutState],
            clockCardPlacement = ClockCardPlacement.fromStorage(prefs[SettingsKeys.clockCardPlacement], prefs[SettingsKeys.showClockOnNotebooks]),
            remindersEnabled = prefs[SettingsKeys.remindersEnabled] ?: true,
            morningBriefEnabled = prefs[SettingsKeys.morningBriefEnabled] ?: true,
            notifyUntimedTasks = prefs[SettingsKeys.notifyUntimedTasks] ?: false,
            defaultReminderTime = decodeTime(prefs[SettingsKeys.defaultReminderTime]),
            reminderLeadTime = ReminderLeadTime.fromStorage(prefs[SettingsKeys.reminderLeadTime]),
            agendaSwipeLeftAction = AgendaSwipeAction.fromStorage(
                prefs[SettingsKeys.agendaSwipeLeftAction], AgendaSwipeAction.MARK_DONE
            ),
            agendaSwipeRightAction = AgendaSwipeAction.fromStorage(
                prefs[SettingsKeys.agendaSwipeRightAction], AgendaSwipeAction.SET_SCHEDULED
            ),
            agendaGroupingToday = AgendaGrouping.fromStorage(prefs[SettingsKeys.agendaGroupingToday]),
            agendaGroupingUpcoming = AgendaGrouping.fromStorage(prefs[SettingsKeys.agendaGroupingUpcoming]),
            agendaStateFilterToday = AgendaStateFilter.fromStorage(prefs[SettingsKeys.agendaStateFilterToday]),
            agendaStateFilterUpcoming = AgendaStateFilter.fromStorage(prefs[SettingsKeys.agendaStateFilterUpcoming]),
            agendaShowTags = prefs[SettingsKeys.agendaShowTags] ?: true,
            agendaShowFile = prefs[SettingsKeys.agendaShowFile] ?: false,
            agendaShowTimestamps = prefs[SettingsKeys.agendaShowTimestamps] ?: false,
            agendaDeadlineWarningDays = prefs[SettingsKeys.agendaDeadlineWarningDays]
                ?: GroveSettings.DEFAULT_AGENDA_DEADLINE_WARNING_DAYS,
            weekStart = WeekStart.fromStorage(prefs[SettingsKeys.weekStart]),
            orgDateLocale = DateLocalePreference.fromStorage(prefs[SettingsKeys.orgDateLocale]),
            uiDateLocale = DateLocalePreference.fromStorage(prefs[SettingsKeys.uiDateLocale]),
            agendaWidgetTransparency = prefs[SettingsKeys.agendaWidgetTransparency] ?: 0f,
            agendaWidgetDaysAhead = prefs[SettingsKeys.agendaWidgetDaysAhead] ?: GroveSettings.DEFAULT_AGENDA_WIDGET_DAYS_AHEAD,
            agendaWidgetShowFileName = prefs[SettingsKeys.agendaWidgetShowFileName] ?: false,
            agendaWidgetShowTags = prefs[SettingsKeys.agendaWidgetShowTags] ?: true,
            agendaWidgetShowPriority = prefs[SettingsKeys.agendaWidgetShowPriority] ?: true,
            agendaWidgetFontSize = FontSizePreference.fromStorage(prefs[SettingsKeys.agendaWidgetFontSize]),
            quickAddTargetFile = prefs[SettingsKeys.quickAddTargetFile],
            quickAddHeadingPath = prefs[SettingsKeys.quickAddHeadingPath] ?: "",
            attachPhotoSize = AttachPhotoSize.fromStorage(prefs[SettingsKeys.attachPhotoSize]),
            attachImageWidth = AttachImageWidth.fromStorage(prefs[SettingsKeys.attachImageWidth]),
            attachImageWidthPx = AttachImageWidth.clampPx(prefs[SettingsKeys.attachImageWidthPx] ?: AttachImageWidth.DEFAULT_PX),
            attachFolder = AttachFolder.sanitize(prefs[SettingsKeys.attachFolder]),
            attachAutoTag = AttachAutoTag.sanitize(prefs[SettingsKeys.attachAutoTag]),
        )

    /**
     * Bulk-write an imported settings document in one transaction. Leaves the
     * device-specific vault URI and onboarding flag alone: those don't travel
     * with an export (see [SettingsSerialization]).
     */
    suspend fun applyImported(s: GroveSettings) {
        editSettings { p ->
            writeThemeSelection(p, s.themeSelection)
            p[SettingsKeys.syncAppIconWithTheme] = s.syncAppIconWithTheme
            p[SettingsKeys.appFontSize] = s.appFontSize.storageKey
            p[SettingsKeys.readModeFontSize] = s.readModeFontSize.storageKey
            p[SettingsKeys.editModeFontSize] = s.editModeFontSize.storageKey
            p.remove(SettingsKeys.legacyFontSize)
            p[SettingsKeys.noteOpenMode] = s.defaultNoteOpenMode.storageKey
            p[SettingsKeys.syncMode] = s.syncMode.storageKey
            p[SettingsKeys.periodicSyncMinutes] = s.periodicSyncMinutes
            p[SettingsKeys.todoKeywords] = s.todoKeywords
            p[SettingsKeys.ignoreList] = s.ignoreList
            if (s.defaultPriority == null) p.remove(SettingsKeys.defaultPriority)
            else p[SettingsKeys.defaultPriority] = s.defaultPriority.toString()
            p[SettingsKeys.addIdToNewNotes] = s.addIdToNewNotes
            p[SettingsKeys.addCreatedToNewNotes] = s.addCreatedToNewNotes
            p[SettingsKeys.newNoteCursor] = s.newNoteCursor.storageKey
            p[SettingsKeys.autoSaveNotes] = s.autoSaveNotes
            p[SettingsKeys.capitalizeHeadings] = s.capitalizeHeadings
            p[SettingsKeys.highlightCurrentLine] = s.highlightCurrentLine
            p[SettingsKeys.showLineNumbers] = s.showLineNumbers
            p[SettingsKeys.notebookModes] = encodeModes(s.notebookModes)
            p.remove(SettingsKeys.notebookIcons)
            p[SettingsKeys.showTagsInOutline] = s.showTagsInOutline
            p[SettingsKeys.showTimestampsInOutline] = s.showTimestampsInOutline
            p[SettingsKeys.showKeywordsInOutline] = s.showKeywordsInOutline
            p[SettingsKeys.showPreface] = s.showPreface
            p[SettingsKeys.showPropertyDrawers] = s.showPropertyDrawers
            p[SettingsKeys.remindersEnabled] = s.remindersEnabled
            p[SettingsKeys.morningBriefEnabled] = s.morningBriefEnabled
            p[SettingsKeys.notifyUntimedTasks] = s.notifyUntimedTasks
            p[SettingsKeys.defaultReminderTime] = encodeTime(s.defaultReminderTime)
            p[SettingsKeys.reminderLeadTime] = s.reminderLeadTime.storageKey
            p[SettingsKeys.agendaSwipeLeftAction] = s.agendaSwipeLeftAction.storageKey
            p[SettingsKeys.agendaSwipeRightAction] = s.agendaSwipeRightAction.storageKey
            p[SettingsKeys.agendaGroupingToday] = s.agendaGroupingToday.storageKey
            p[SettingsKeys.agendaGroupingUpcoming] = s.agendaGroupingUpcoming.storageKey
            p[SettingsKeys.agendaStateFilterToday] = s.agendaStateFilterToday.storageKey
            p[SettingsKeys.agendaStateFilterUpcoming] = s.agendaStateFilterUpcoming.storageKey
            p[SettingsKeys.agendaShowTags] = s.agendaShowTags
            p[SettingsKeys.agendaShowFile] = s.agendaShowFile
            p[SettingsKeys.agendaShowTimestamps] = s.agendaShowTimestamps
            p[SettingsKeys.agendaDeadlineWarningDays] = s.agendaDeadlineWarningDays
            p[SettingsKeys.weekStart] = s.weekStart.storageKey
            p[SettingsKeys.orgDateLocale] = s.orgDateLocale.storageKey
            p[SettingsKeys.uiDateLocale] = s.uiDateLocale.storageKey
            DateLocales.orgOverride = s.orgDateLocale.toLocaleOverride()
            DateLocales.uiOverride = s.uiDateLocale.toLocaleOverride()
            p[SettingsKeys.agendaWidgetTransparency] = s.agendaWidgetTransparency
            p[SettingsKeys.agendaWidgetDaysAhead] = s.agendaWidgetDaysAhead
            p[SettingsKeys.agendaWidgetShowFileName] = s.agendaWidgetShowFileName
            p[SettingsKeys.agendaWidgetShowTags] = s.agendaWidgetShowTags
            p[SettingsKeys.agendaWidgetShowPriority] = s.agendaWidgetShowPriority
            p[SettingsKeys.agendaWidgetFontSize] = s.agendaWidgetFontSize.storageKey
            s.quickAddTargetFile?.let { p[SettingsKeys.quickAddTargetFile] = it } ?: p.remove(SettingsKeys.quickAddTargetFile)
            p[SettingsKeys.quickAddHeadingPath] = s.quickAddHeadingPath
            p[SettingsKeys.autoArchiveDoneItems] = s.autoArchiveDoneItems
            s.autoArchiveFile?.let { p[SettingsKeys.autoArchiveFile] = it } ?: p.remove(SettingsKeys.autoArchiveFile)
            p[SettingsKeys.autoArchiveHeadingPath] = s.autoArchiveHeadingPath
            p[SettingsKeys.clockOutWhenDone] = s.clockOutWhenDone
            p[SettingsKeys.discardZeroClocks] = s.discardZeroClocks
            p[SettingsKeys.clockNotification] = s.clockNotification
            s.clockInState?.let { p[SettingsKeys.clockInState] = it } ?: p.remove(SettingsKeys.clockInState)
            s.clockOutState?.let { p[SettingsKeys.clockOutState] = it } ?: p.remove(SettingsKeys.clockOutState)
            p[SettingsKeys.clockCardPlacement] = s.clockCardPlacement.storageKey
            p.remove(SettingsKeys.showClockOnNotebooks)
            s.lastRefileFile?.let { p[SettingsKeys.lastRefileFile] = it } ?: p.remove(SettingsKeys.lastRefileFile)
            p[SettingsKeys.lastRefileHeadingPath] = s.lastRefileHeadingPath
            p[SettingsKeys.attachPhotoSize] = s.attachPhotoSize.storageKey
            p[SettingsKeys.attachImageWidth] = s.attachImageWidth.storageKey
            p[SettingsKeys.attachImageWidthPx] = AttachImageWidth.clampPx(s.attachImageWidthPx)
            p[SettingsKeys.attachFolder] = AttachFolder.sanitize(s.attachFolder)
            p[SettingsKeys.attachAutoTag] = AttachAutoTag.sanitize(s.attachAutoTag)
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
            mode = prefs[SettingsKeys.themeMode],
            light = prefs[SettingsKeys.lightTheme],
            dark = prefs[SettingsKeys.darkTheme],
            legacyTheme = prefs[SettingsKeys.legacyTheme],
            onboardingDone = prefs[SettingsKeys.onboardingDone] ?: false,
        )

    private fun writeThemeSelection(p: MutablePreferences, selection: ThemeSelection) {
        val s = selection.sanitized()
        p[SettingsKeys.themeMode] = s.mode.storageKey
        p[SettingsKeys.lightTheme] = s.light.storageKey
        p[SettingsKeys.darkTheme] = s.dark.storageKey
        // SettingsKeys.legacyTheme is left as-is: themeMode wins once present, and a
        // downgraded install still finds the theme it last had.
    }

    suspend fun setSyncAppIconWithTheme(enabled: Boolean) {
        editSettings { it[SettingsKeys.syncAppIconWithTheme] = enabled }
    }

    suspend fun setAppFontSize(fontSize: FontSizePreference) {
        editSettings { it[SettingsKeys.appFontSize] = fontSize.storageKey }
    }

    suspend fun setDefaultNoteOpenMode(mode: NoteOpenMode) {
        editSettings { it[SettingsKeys.noteOpenMode] = mode.storageKey }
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
            if (done && it[SettingsKeys.themeMode] == null && it[SettingsKeys.legacyTheme] == null) {
                writeThemeSelection(it, ThemeSelection.defaultFor(onboardingDone = false))
            }
            it[SettingsKeys.onboardingDone] = done
            if (seenChangelogBuild != null) it[SettingsKeys.lastSeenChangelogBuild] = seenChangelogBuild
        }
    }

    suspend fun setLastSeenChangelogBuild(build: Int) {
        editSettings { it[SettingsKeys.lastSeenChangelogBuild] = build }
    }

    suspend fun setExactAlarmAccessLastKnown(granted: Boolean) {
        editSettings { it[SettingsKeys.exactAlarmAccessLastKnown] = granted }
    }

    suspend fun markExactAlarmPromptHandled() {
        editSettings { it[SettingsKeys.exactAlarmPromptHandled] = true }
    }

    suspend fun markClockNotificationPermissionAsked() {
        editSettings { it[SettingsKeys.clockNotificationPermissionAsked] = true }
    }

    suspend fun markClockNotificationsOffHintShown() {
        editSettings { it[SettingsKeys.clockNotificationsOffHintShown] = true }
    }

    suspend fun markClockLiveUpdatesPromptShown() {
        editSettings { it[SettingsKeys.clockLiveUpdatesPromptShown] = true }
    }

    /**
     * Seed [GroveSettings.newBadgeBaseline] the first time the "NEW" badge framework
     * runs, then never touch it again. A fresh install has already stamped
     * [SettingsKeys.lastSeenChangelogBuild] with [currentBuild] during onboarding, so the
     * baseline lands on the current build and nothing is badged; an updating install
     * carries its older last-seen build, so features newer than that show a badge.
     * (A rare pre-[SettingsKeys.lastSeenChangelogBuild] install seeds to [currentBuild] and
     * misses this one release's badges — the same tradeoff the What's New check makes.)
     */
    suspend fun ensureNewBadgeBaseline(currentBuild: Int) {
        editSettings { prefs ->
            if (prefs[SettingsKeys.newBadgeBaseline] == null) {
                prefs[SettingsKeys.newBadgeBaseline] = prefs[SettingsKeys.lastSeenChangelogBuild] ?: currentBuild
            }
        }
    }

    /** Retire the badges for [ids] — the user has reached those features. */
    suspend fun markNewFeaturesSeen(ids: Collection<String>) {
        if (ids.isEmpty()) return
        editSettings { prefs ->
            val merged = decodeStringSet(prefs[SettingsKeys.seenNewFeatures]) + ids
            prefs[SettingsKeys.seenNewFeatures] = merged.joinToString(";")
        }
    }

    suspend fun setVaultTreeUri(uri: String) {
        editSettings { it[SettingsKeys.vaultTreeUri] = uri }
    }

    suspend fun clearVaultTreeUri() {
        editSettings { it.remove(SettingsKeys.vaultTreeUri) }
    }

    suspend fun setAutoBackupEnabled(enabled: Boolean) {
        editSettings { it[SettingsKeys.autoBackupEnabled] = enabled }
    }

    suspend fun setAutoBackupIntervalDays(days: Int) {
        editSettings { it[SettingsKeys.autoBackupIntervalDays] = days.coerceIn(1, 90) }
    }

    suspend fun setAutoBackupRetentionCount(count: Int) {
        editSettings { it[SettingsKeys.autoBackupRetentionCount] = count.coerceIn(1, 100) }
    }

    suspend fun setAutoBackupFullIntervalDays(days: Int) {
        editSettings { it[SettingsKeys.autoBackupFullIntervalDays] = days.coerceIn(1, 365) }
    }

    suspend fun setAutoBackupFullRetentionCount(count: Int) {
        editSettings { it[SettingsKeys.autoBackupFullRetentionCount] = count.coerceIn(1, 100) }
    }

    /**
     * Point the automatic backup at [uri]. A different folder has never been written,
     * so the status and last-write hash reset: the next write is never skipped as unchanged.
     */
    suspend fun setAutoBackupTreeUri(uri: String?) {
        editSettings { prefs ->
            if (prefs[SettingsKeys.autoBackupTreeUri] == uri) return@editSettings
            if (uri == null) prefs.remove(SettingsKeys.autoBackupTreeUri) else prefs[SettingsKeys.autoBackupTreeUri] = uri
            prefs.remove(SettingsKeys.autoBackupLastSuccessAt)
            prefs.remove(SettingsKeys.autoBackupLastFullAt)
            prefs.remove(SettingsKeys.autoBackupLastHash)
            prefs[SettingsKeys.autoBackupLastError] = false
            prefs.remove(SettingsKeys.autoBackupLastErrorMessage)
        }
    }

    override suspend fun recordAutoBackupSuccess(treeUri: String, at: Long, hash: String) {
        editSettings { prefs ->
            // A write that finished after the user switched folders isn't this folder's status.
            if (prefs[SettingsKeys.autoBackupTreeUri] != treeUri) return@editSettings
            prefs[SettingsKeys.autoBackupLastSuccessAt] = at
            prefs[SettingsKeys.autoBackupLastHash] = hash
            prefs[SettingsKeys.autoBackupLastError] = false
            prefs.remove(SettingsKeys.autoBackupLastErrorMessage)
        }
    }

    override suspend fun recordAutoBackupFullSuccess(treeUri: String, at: Long, hash: String) {
        editSettings { prefs ->
            if (prefs[SettingsKeys.autoBackupTreeUri] != treeUri) return@editSettings
            prefs[SettingsKeys.autoBackupLastFullAt] = at
            prefs[SettingsKeys.autoBackupLastSuccessAt] = at
            prefs[SettingsKeys.autoBackupLastHash] = hash
            prefs[SettingsKeys.autoBackupLastError] = false
            prefs.remove(SettingsKeys.autoBackupLastErrorMessage)
        }
    }

    /** A failed write: show the error and forget the hash so the next attempt isn't skipped. */
    override suspend fun recordAutoBackupFailure(treeUri: String, message: String?) {
        editSettings { prefs ->
            if (prefs[SettingsKeys.autoBackupTreeUri] != treeUri) return@editSettings
            prefs[SettingsKeys.autoBackupLastError] = true
            prefs.remove(SettingsKeys.autoBackupLastHash)
            val reason = message?.trim()?.take(200)
            if (reason.isNullOrEmpty()) {
                prefs.remove(SettingsKeys.autoBackupLastErrorMessage)
            } else {
                prefs[SettingsKeys.autoBackupLastErrorMessage] = reason
            }
        }
    }

    suspend fun ackProviderWarning(uri: String) {
        editSettings { it[SettingsKeys.providerWarningAckedUri] = uri }
    }

    suspend fun dismissProviderBanner(uri: String) {
        editSettings { it[SettingsKeys.providerBannerDismissedUri] = uri }
    }

    suspend fun setTodoKeywords(config: String) {
        editSettings { it[SettingsKeys.todoKeywords] = config }
    }

    suspend fun setIgnoreList(value: String) {
        editSettings { it[SettingsKeys.ignoreList] = value }
    }

    suspend fun markIgnoreListImportCheckDone() {
        editSettings { it[SettingsKeys.ignoreListImportCheckDone] = true }
    }

    suspend fun setIgnoreListImportedFromFile(value: Boolean) {
        editSettings { it[SettingsKeys.ignoreListImportedFromFile] = value }
    }

    suspend fun setIgnoreListLegacyFileEmpty(value: Boolean) {
        editSettings { it[SettingsKeys.ignoreListLegacyFileEmpty] = value }
    }

    suspend fun setDefaultPriority(priority: Char?) {
        editSettings {
            if (priority == null) it.remove(SettingsKeys.defaultPriority)
            else it[SettingsKeys.defaultPriority] = priority.toString()
        }
    }

    suspend fun setAddIdToNewNotes(enabled: Boolean) {
        editSettings { it[SettingsKeys.addIdToNewNotes] = enabled }
    }

    suspend fun setAddCreatedToNewNotes(enabled: Boolean) {
        editSettings { it[SettingsKeys.addCreatedToNewNotes] = enabled }
    }

    suspend fun setOutlineToggle(key: OutlineToggle, enabled: Boolean) {
        editSettings {
            it[
                when (key) {
                    OutlineToggle.TAGS -> SettingsKeys.showTagsInOutline
                    OutlineToggle.TIMESTAMPS -> SettingsKeys.showTimestampsInOutline
                    OutlineToggle.KEYWORDS -> SettingsKeys.showKeywordsInOutline
                }
            ] = enabled
        }
    }

    suspend fun setShowPreface(enabled: Boolean) {
        editSettings { it[SettingsKeys.showPreface] = enabled }
    }

    suspend fun setShowPropertyDrawers(enabled: Boolean) {
        editSettings { it[SettingsKeys.showPropertyDrawers] = enabled }
    }

    suspend fun setRemindersEnabled(enabled: Boolean) {
        editSettings { it[SettingsKeys.remindersEnabled] = enabled }
    }

    suspend fun setMorningBriefEnabled(enabled: Boolean) {
        editSettings { it[SettingsKeys.morningBriefEnabled] = enabled }
    }

    suspend fun setNotifyUntimedTasks(enabled: Boolean) {
        editSettings { it[SettingsKeys.notifyUntimedTasks] = enabled }
    }

    suspend fun setDefaultReminderTime(time: LocalTime) {
        editSettings { it[SettingsKeys.defaultReminderTime] = encodeTime(time) }
    }

    suspend fun setReminderLeadTime(leadTime: ReminderLeadTime) {
        editSettings { it[SettingsKeys.reminderLeadTime] = leadTime.storageKey }
    }

    suspend fun setAgendaSwipeLeftAction(action: AgendaSwipeAction) {
        editSettings { it[SettingsKeys.agendaSwipeLeftAction] = action.storageKey }
    }

    suspend fun setAgendaSwipeRightAction(action: AgendaSwipeAction) {
        editSettings { it[SettingsKeys.agendaSwipeRightAction] = action.storageKey }
    }

    override suspend fun setAgendaGroupingToday(grouping: AgendaGrouping) {
        editSettings { it[SettingsKeys.agendaGroupingToday] = grouping.storageKey }
    }

    override suspend fun setAgendaGroupingUpcoming(grouping: AgendaGrouping) {
        editSettings { it[SettingsKeys.agendaGroupingUpcoming] = grouping.storageKey }
    }

    override suspend fun setAgendaStateFilterToday(filter: AgendaStateFilter) {
        editSettings { it[SettingsKeys.agendaStateFilterToday] = filter.storageKey }
    }

    override suspend fun setAgendaStateFilterUpcoming(filter: AgendaStateFilter) {
        editSettings { it[SettingsKeys.agendaStateFilterUpcoming] = filter.storageKey }
    }

    override suspend fun setAgendaShowTags(show: Boolean) {
        editSettings { it[SettingsKeys.agendaShowTags] = show }
    }

    override suspend fun setAgendaShowFile(show: Boolean) {
        editSettings { it[SettingsKeys.agendaShowFile] = show }
    }

    override suspend fun setAgendaShowTimestamps(show: Boolean) {
        editSettings { it[SettingsKeys.agendaShowTimestamps] = show }
    }

    suspend fun setAgendaDeadlineWarningDays(days: Int) {
        editSettings {
            it[SettingsKeys.agendaDeadlineWarningDays] = days.coerceIn(0, GroveSettings.MAX_AGENDA_DEADLINE_WARNING_DAYS)
        }
    }

    suspend fun setWeekStart(weekStart: WeekStart) {
        editSettings { it[SettingsKeys.weekStart] = weekStart.storageKey }
    }

    suspend fun setOrgDateLocale(locale: DateLocalePreference) {
        DateLocales.orgOverride = locale.toLocaleOverride()
        editSettings { it[SettingsKeys.orgDateLocale] = locale.storageKey }
    }

    suspend fun setUiDateLocale(locale: DateLocalePreference) {
        DateLocales.uiOverride = locale.toLocaleOverride()
        editSettings { it[SettingsKeys.uiDateLocale] = locale.storageKey }
    }

    suspend fun setQuickAddTarget(fileName: String, headingPath: List<String>) {
        editSettings { prefs ->
            prefs[SettingsKeys.quickAddTargetFile] = fileName
            prefs[SettingsKeys.quickAddHeadingPath] = headingPath.joinToString("/")
        }
    }

    override suspend fun setLastRefileTarget(fileName: String, headingPath: List<String>) {
        editSettings { prefs ->
            prefs[SettingsKeys.lastRefileFile] = fileName
            prefs[SettingsKeys.lastRefileHeadingPath] = headingPath.joinToString("/")
        }
    }

    suspend fun setAttachPhotoSize(size: AttachPhotoSize) {
        dataStore.edit { it[SettingsKeys.attachPhotoSize] = size.storageKey }
    }

    suspend fun setAttachImageWidth(mode: AttachImageWidth) {
        dataStore.edit { it[SettingsKeys.attachImageWidth] = mode.storageKey }
    }

    suspend fun setAttachImageWidthPx(px: Int) {
        dataStore.edit { it[SettingsKeys.attachImageWidthPx] = AttachImageWidth.clampPx(px) }
    }

    /** Stores [folder] normalized; an invalid value is ignored (the dialog validates first). */
    suspend fun setAttachFolder(folder: String) {
        val normalized = AttachFolder.normalize(folder) ?: return
        dataStore.edit { it[SettingsKeys.attachFolder] = normalized }
    }

    /** Stores [tag] trimmed (empty for no tag); an invalid value is ignored (the dialog validates first). */
    suspend fun setAttachAutoTag(tag: String) {
        val normalized = AttachAutoTag.normalize(tag) ?: return
        dataStore.edit { it[SettingsKeys.attachAutoTag] = normalized }
    }


}
