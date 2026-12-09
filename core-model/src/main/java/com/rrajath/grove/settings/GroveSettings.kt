package com.rrajath.grove.coremodel.settings

import com.rrajath.grove.coreorg.org.ClockOutPolicy
import com.rrajath.grove.coreorg.org.NotePlacement
import java.time.LocalTime

/** Whether a [PinnedItem] pins a notebook file or a folder. */
enum class PinKind(val tag: Char) { FILE('f'), FOLDER('d') }

/**
 * One entry in the unified, chronologically-ordered pin list ([GroveSettings.pinnedItems]).
 *
 * Persisted as a single token `<tag><path>` with no separator: the first char is
 * [PinKind.tag] (`f`/`d`), the rest is the raw vault-relative path. A path can
 * contain `:` but never `;` (the list separator), so a fixed 1-char prefix is
 * unambiguous where a `d:`-style prefix would not be.
 */
data class PinnedItem(val kind: PinKind, val path: String) {
    fun encode(): String = "${kind.tag}$path"

    companion object {
        fun decode(token: String): PinnedItem? {
            if (token.length < 2) return null
            val kind = PinKind.entries.firstOrNull { it.tag == token[0] } ?: return null
            return PinnedItem(kind, token.substring(1))
        }

        /**
         * Fold the two legacy per-type pin lists into one unified list. The old
         * lists carry no cross-order, so this reproduces what the strip showed
         * before: folders first, then files.
         */
        fun fromLegacy(pinnedNotebooks: List<String>, pinnedFolders: List<String>): List<PinnedItem> =
            pinnedFolders.map { PinnedItem(PinKind.FOLDER, it) } +
                pinnedNotebooks.map { PinnedItem(PinKind.FILE, it) }
    }
}

data class GroveSettings(
    /** Light/Dark/System mode plus the chosen light and dark themes; resolve it for the screen. */
    val themeSelection: ThemeSelection = ThemeSelection(),
    /** When true, the launcher icon and drawer logo follow the resolved theme; otherwise they stay the default dark mark. */
    val syncAppIconWithTheme: Boolean = false,
    /**
     * App-wide text-size baseline (Settings § Look and Feel). Scales every `sp`-sized
     * text in the app from a single lever. [readModeFontSize] / [editModeFontSize]
     * compound on top of this for note content only, so App=Large + Read=Large ≈
     * 1.12 × 1.12.
     */
    val appFontSize: FontSizePreference = FontSizePreference.MEDIUM,
    /** Read mode: scales the rendered note (Settings § Notes). App chrome is unaffected. */
    val readModeFontSize: FontSizePreference = FontSizePreference.MEDIUM,
    /** Edit mode: scales the editor text field (Settings § Notes). App chrome is unaffected. */
    val editModeFontSize: FontSizePreference = FontSizePreference.MEDIUM,
    val defaultNoteOpenMode: NoteOpenMode = NoteOpenMode.READ,
    val onboardingDone: Boolean = false,
    /**
     * `BuildConfig.VERSION_CODE` last shown by the What's New modal; device-specific like
     * [onboardingDone], so deliberately left out of [com.rrajath.grove.settings.SettingsSerialization].
     * Keyed on versionCode (the numeric form of versionName, see CHANGELOG.md's "Versioning"
     * section) rather than the version string so the "seen since" comparison stays plain integer
     * ordering.
     */
    val lastSeenChangelogBuild: Int? = null,
    /**
     * `BuildConfig.VERSION_CODE` the "NEW" feature-badge framework was first seeded at
     * (see [SettingsRepository.ensureNewBadgeBaseline]). A feature badges only for
     * installs already on an *older* build than the feature shipped in — i.e. updates,
     * never fresh installs. Written once and never moved after; device-specific like
     * [lastSeenChangelogBuild], so deliberately left out of [SettingsSerialization].
     */
    val newBadgeBaseline: Int? = null,
    /**
     * Ids of `ui/newbadge` features the user has already reached; their badges no
     * longer show. Device-specific, like [newBadgeBaseline] — not exported.
     */
    val seenNewFeatures: Set<String> = emptySet(),
    /**
     * Exact-alarm access ("Alarms & reminders") as last seen by
     * [com.rrajath.grove.reminders.ExactAlarmAccessWatcher]; null until the first check.
     * A difference from the live value means every future reminder's alarm must be
     * re-armed. Device-specific, like [onboardingDone]: not exported.
     */
    val exactAlarmAccessLastKnown: Boolean? = null,
    /**
     * True once the one-time "Get reminders on time" dialog was answered (Allow or Not now);
     * it never shows again after that. Device-specific, like [onboardingDone]: not exported.
     */
    val exactAlarmPromptHandled: Boolean = false,
    /**
     * True once the first clock-in asked for notification access (granted or not), so the
     * system prompt shows at most once. Device-specific, like [onboardingDone]: not exported.
     */
    val clockNotificationPermissionAsked: Boolean = false,
    /**
     * The one-time "Clock notifications are off" hint was shown (a clock ran with
     * notifications blocked after the permission prompt had been used). Device-specific: not exported.
     */
    val clockNotificationsOffHintShown: Boolean = false,
    /**
     * The one-time "Turn on Live Updates" dialog was shown (Android 16+, a clock ran with
     * notifications on but Live Updates off for the app). Device-specific: not exported.
     */
    val clockLiveUpdatesPromptShown: Boolean = false,
    /**
     * The vault URI whose "this folder isn't on your device" warning was answered with
     * Use anyway. A different non-local folder warns again. Device-specific: not exported.
     */
    val providerWarningAckedUri: String? = null,
    /** The vault URI whose Notebooks provider banner was dismissed. Device-specific: not exported. */
    val providerBannerDismissedUri: String? = null,
    /** Persisted SAF tree URI of the sync folder; null until the user picks one. */
    val vaultTreeUri: String? = null,
    /** Settings > Backup: keep `<app name>-settings.json` up to date in [autoBackupTreeUri]. Device-specific: not exported. */
    val autoBackupEnabled: Boolean = false,
    /** Persisted SAF tree URI of the automatic-backup folder; kept when the toggle goes off. Device-specific: not exported. */
    val autoBackupTreeUri: String? = null,
    /** Epoch millis of the last successful automatic-backup write; drives the status line. Device-specific: not exported. */
    val autoBackupLastSuccessAt: Long? = null,
    /** True after a failed automatic-backup write, cleared by the next success. Device-specific: not exported. */
    val autoBackupLastError: Boolean = false,
    /**
     * SHA-256 of the JSON last written by the automatic backup, so a cold start doesn't
     * rewrite unchanged content. Device-specific: not exported.
     */
    val autoBackupLastHash: String? = null,
    val syncMode: SyncMode = SyncMode.ON_OPEN_CLOSE,
    val periodicSyncMinutes: Int = 30,
    /** Org TODO keyword config, `|` splits done-type ("TODO IN-PROGRESS | DONE CANCELLED"). */
    val todoKeywords: String = DEFAULT_TODO_KEYWORDS,
    /** Settings § Notebooks: newline-separated file/folder/pattern entries, never descended into or indexed. */
    val ignoreList: String = "",
    /**
     * Device-local: true once the one-time `.orgzlyignore` check has run, so it
     * never re-runs — regardless of what it found. Guards against re-importing
     * (or re-flagging empty/missing) after the user clears the list. Not
     * included in SettingsSerialization — same treatment as [onboardingDone].
     */
    val ignoreListImportCheckDone: Boolean = false,
    /**
     * Device-local: true only if the one-time `.orgzlyignore` check actually
     * found the file *and* it had at least one importable pattern, which was
     * then merged into [ignoreList]. False for both "no `.orgzlyignore` file at
     * all" and "found but empty" — see [ignoreListLegacyFileEmpty] for the
     * latter. Not included in SettingsSerialization — same treatment as
     * [onboardingDone].
     */
    val ignoreListImportedFromFile: Boolean = false,
    /**
     * Device-local: true if the one-time `.orgzlyignore` check found the file
     * but it had no importable patterns (blank/comment/negated lines only), so
     * [ignoreList] was left untouched. Distinguishes "found but empty" from "no
     * `.orgzlyignore` file at all" for the Settings § Notebooks messaging. Not
     * included in SettingsSerialization — same treatment as [onboardingDone].
     */
    val ignoreListLegacyFileEmpty: Boolean = false,
    /** Default priority for the metadata sheet; null = none. */
    val defaultPriority: Char? = null,
    val addIdToNewNotes: Boolean = false,
    val addCreatedToNewNotes: Boolean = true,
    /** Where the caret lands in a note created for immediate editing (outline "+" FAB). */
    val newNoteCursor: NewNoteCursor = NewNoteCursor.BODY,
    /**
     * Whether an editor writes the buffer to disk on its own after a 5s pause in
     * typing. Off means the file changes only when the user asks: the floppy icon,
     * or Save in the leave-with-unsaved-changes dialog.
     */
    val autoSaveNotes: Boolean = true,
    /**
     * Whether the editors uppercase the first letter typed into an org heading
     * (including right after a TODO keyword). Off leaves capitalization to the keyboard.
     */
    val capitalizeHeadings: Boolean = true,
    /**
     * Whether the editors tint the logical line holding the caret, so a line that
     * soft-wraps reads as one line. On by default.
     */
    val highlightCurrentLine: Boolean = true,
    /**
     * Whether the file-backed editors show a gutter of the buffer's real file line
     * numbers (tap one to select its line, drag to select a range). Off by default.
     */
    val showLineNumbers: Boolean = false,
    /** Per-notebook last-used note mode overrides: "file.org" → "read"/"edit". */
    val notebookModes: Map<String, String> = emptyMap(),
    /** Per-notebook monogram color overrides: "file.org" → palette key ("green"…). */
    val notebookColors: Map<String, String> = emptyMap(),
    /** Per-folder icon color overrides, keyed by vault-relative dir: "projects/clients" → palette key. */
    val folderColors: Map<String, String> = emptyMap(),
    val captureNotification: Boolean = false,
    /** .org file that receives content shared into Grove from other apps. */
    val shareTargetFile: String = DEFAULT_SHARE_TARGET,
    /** '/'-separated heading path within [shareTargetFile]; empty = the file's top level. */
    val shareTargetHeadingPath: String = "",
    /** Whether shared items become the first or the last child of the share target. */
    val shareInsertPlacement: NotePlacement = NotePlacement.BOTTOM,
    /** Fetch a shared link's page title over the network (plain HTTP, then a hidden-WebView fallback). */
    val fetchSharedLinkTitles: Boolean = true,
    // Outline display toggles (PRD §5.3)
    val showTagsInOutline: Boolean = true,
    val showTimestampsInOutline: Boolean = true,
    val showKeywordsInOutline: Boolean = true,
    /**
     * Single chronologically-ordered pin list across both notebooks and folders;
     * first = topmost. Order in this list is the display order of the Pinned
     * strip (append on pin, remove on unpin).
     */
    val pinnedItems: List<PinnedItem> = emptyList(),
    /** Read mode: show a collapsible section for file-level `#+` keyword lines. */
    val showPreface: Boolean = true,
    /** Read mode: show collapsible sections for `:PROPERTIES:` drawers. */
    val showPropertyDrawers: Boolean = true,
    /** Notebook list label: raw file name, or the `#+TITLE:` cached in the index. */
    val notebookDisplayNameMode: NotebookDisplayNameMode = NotebookDisplayNameMode.FILENAME,
    /** Notebook list: show the per-file icon tile at the start of each row. */
    val showNotebookFileIcons: Boolean = true,
    /**
     * Notebook list: collapse the folder tree to a flat file list. Every `.org`
     * file shows as its own row with its folder path as a subtitle; folder rows,
     * the drill-down view, and expand/collapse all are hidden.
     */
    val flattenNotebookFolders: Boolean = false,
    /** Notebook list sort key; pinned notebooks/folders keep their pin order regardless. */
    val notebookSortKey: NotebookSortKey = NotebookSortKey.ALPHABETICAL,
    /** Notebook list sort direction (pairs with [notebookSortKey]); true = A→Z / oldest→newest. */
    val notebookSortAscending: Boolean = true,
    /** Destination file of the most recent successful refile; null until one has happened. */
    val lastRefileFile: String? = null,
    /** '/'-separated heading path within [lastRefileFile]; empty = top level. */
    val lastRefileHeadingPath: String = "",
    /** Auto-refile a task to [autoArchiveFile] the moment it's marked with a done-type keyword. */
    val autoArchiveDoneItems: Boolean = false,
    /** Fallback archive destination used when a heading has no `ARCHIVE` property/keyword of its own. */
    val autoArchiveFile: String? = null,
    /** '/'-separated heading path within [autoArchiveFile]; empty = top level. */
    val autoArchiveHeadingPath: String = "",
    /** Marking a heading done closes a clock running on it (`org-clock-out-when-done`). */
    val clockOutWhenDone: Boolean = true,
    /** A clock closed at `0:00` is deleted, not logged (`org-clock-out-remove-zero-time-clocks`). */
    val discardZeroClocks: Boolean = true,
    /** Ongoing notification for the running clock (see `clock` package). */
    val clockNotification: Boolean = true,
    /** Keyword a heading switches to when clocked in (`org-clock-in-switch-to-state`); null = unchanged. */
    val clockInState: String? = null,
    /** Keyword a heading switches to when clocked out (`org-clock-out-switch-to-state`); null = unchanged. */
    val clockOutState: String? = null,
    /** Where the running clock's card shows: Notebooks banner, drawer card, both or neither (Settings › Clocking). */
    val clockCardPlacement: ClockCardPlacement = ClockCardPlacement.BOTH,
    /** SCHEDULED/DEADLINE reminder notifications (see `reminders` package). */
    val remindersEnabled: Boolean = true,
    /** Daily digest ("You have X tasks due today") opt-in; requires [remindersEnabled] too. */
    val morningBriefEnabled: Boolean = true,
    /**
     * Fire a separate notification for every task/event whose SCHEDULED, DEADLINE
     * or active timestamp lands on a day with no time-of-day, at
     * [defaultReminderTime] on that day. Off by default (those rows only feed the
     * daily digest); requires [remindersEnabled] too.
     */
    val notifyUntimedTasks: Boolean = false,
    /** Time of day used for date-only SCHEDULED/DEADLINE/active stamps (no time-of-day). */
    val defaultReminderTime: LocalTime = LocalTime.of(9, 0),
    /** How far ahead of a timestamp's own time-of-day the "due" notification fires. */
    val reminderLeadTime: ReminderLeadTime = ReminderLeadTime.AT_TIME,
    /** Agenda row swipe-left/swipe-right gestures (Settings § Agenda). */
    val agendaSwipeLeftAction: AgendaSwipeAction = AgendaSwipeAction.MARK_DONE,
    val agendaSwipeRightAction: AgendaSwipeAction = AgendaSwipeAction.SET_SCHEDULED,
    // Agenda levers panel: sticky across visits, unlike the Today/Upcoming tab
    // itself. Tracked separately per tab so picking e.g. "Tag" grouping while on
    // Today doesn't silently re-bucket Upcoming (and vice versa) — each tab
    // remembers its own choice, with Upcoming's own default staying "Date".
    val agendaGroupingToday: AgendaGrouping = AgendaGrouping.DATE,
    val agendaGroupingUpcoming: AgendaGrouping = AgendaGrouping.DATE,
    val agendaStateFilterToday: AgendaStateFilter = AgendaStateFilter.Open,
    val agendaStateFilterUpcoming: AgendaStateFilter = AgendaStateFilter.Open,
    val agendaShowTags: Boolean = true,
    val agendaShowFile: Boolean = false,
    /**
     * Adds the SCHEDULED date chip and the bare-active-timestamp `●` chip
     * alongside whatever DEADLINE indicators a row already always shows.
     */
    val agendaShowTimestamps: Boolean = false,
    /**
     * How many days before a DEADLINE the Agenda's Today tab starts listing it
     * under "Due soon" (Emacs's `org-deadline-warning-days`). A deadline's own
     * `-Nd` cookie overrides it; 0 turns prewarnings off.
     */
    val agendaDeadlineWarningDays: Int = DEFAULT_AGENDA_DEADLINE_WARNING_DAYS,
    /** First column of month calendars (planning sheet, insert timestamp, Dailies picker). */
    val weekStart: WeekStart = WeekStart.SYSTEM,
    /** Language for day/month names written into `.org` files (timestamps, datetrees, `%month`/`%day`). */
    val orgDateLocale: DateLocalePreference = DateLocalePreference.SYSTEM,
    /** Language for reader-facing dates displayed in the UI, widgets, and notifications. */
    val uiDateLocale: DateLocalePreference = DateLocalePreference.SYSTEM,
    /** Agenda ledger home-screen widget background transparency: 0 = opaque, 1 = fully transparent. */
    val agendaWidgetTransparency: Float = 0f,
    /** How many days ahead the Agenda ledger widget shows, beyond Overdue/Today. */
    val agendaWidgetDaysAhead: Int = 14,
    /**
     * Widget-only appearance toggles, deliberately separate from [agendaShowTags] /
     * [agendaShowFile] (the in-app Agenda screen's own levers): changing how the
     * widget looks should never silently change the in-app screen too.
     */
    val agendaWidgetShowFileName: Boolean = false,
    val agendaWidgetShowTags: Boolean = true,
    val agendaWidgetShowPriority: Boolean = true,
    val agendaWidgetFontSize: FontSizePreference = FontSizePreference.MEDIUM,
    /**
     * Where the widget's quick-add composer saves a task. null = follow
     * [shareTargetFile], which is what the composer always used before this
     * lever existed, so an update never moves anyone's tasks on its own.
     */
    val quickAddTargetFile: String? = null,
    /** '/'-separated heading path within [quickAddTargetFile]; empty = bottom of the file. */
    val quickAddHeadingPath: String = "",
    /**
     * Notebooks screen: directory paths whose folder rows are expanded in the
     * inline tree. Device-specific view state, like [onboardingDone] — deliberately
     * left out of [com.rrajath.grove.settings.SettingsSerialization] and
     * [applyImported].
     */
    val expandedFolders: Set<String> = emptySet(),
    /** True once the first-open folder-expansion heuristic has run for this vault. */
    val notebooksTreeDefaultsApplied: Boolean = false,
    /** Settings § Attachments (experimental): resize target for Camera and Photos images. */
    val attachPhotoSize: AttachPhotoSize = AttachPhotoSize.ORIGINAL,
    /** Settings § Attachments: default read-mode image width mode. */
    val attachImageWidth: AttachImageWidth = AttachImageWidth.FIT,
    /** Settings § Attachments: image width in px when [attachImageWidth] is FIXED. */
    val attachImageWidthPx: Int = AttachImageWidth.DEFAULT_PX,
    /** Settings § Attachments: the attachment folder, always valid with one trailing `/` ([AttachFolder]). */
    val attachFolder: String = AttachFolder.DEFAULT,
    /** Settings § Attachments: tag added to headings files are attached to, no colons; empty for none ([AttachAutoTag]). */
    val attachAutoTag: String = AttachAutoTag.DEFAULT,
) {
    /** Pinned notebook file names in pin order — derived view of [pinnedItems]. */
    val pinnedNotebooks: List<String>
        get() = pinnedItems.filter { it.kind == PinKind.FILE }.map { it.path }

    /** Pinned folder paths (vault-relative dirs) in pin order — derived view of [pinnedItems]. */
    val pinnedFolders: List<String>
        get() = pinnedItems.filter { it.kind == PinKind.FOLDER }.map { it.path }

    /** What closing a clock does, from [clockOutWhenDone] and [discardZeroClocks]. */
    val clockOutPolicy: ClockOutPolicy
        get() = ClockOutPolicy(whenDone = clockOutWhenDone, removeZero = discardZeroClocks)

    companion object {
        const val DEFAULT_TODO_KEYWORDS = "TODO IN-PROGRESS | DONE CANCELLED"  // i18n: org keywords, never translate
        const val DEFAULT_SHARE_TARGET = "inbox.org"
        val DEFAULT_REMINDER_TIME: LocalTime = LocalTime.of(9, 0)
        const val DEFAULT_AGENDA_WIDGET_DAYS_AHEAD = 14
        const val DEFAULT_AGENDA_DEADLINE_WARNING_DAYS = 14
        const val MAX_AGENDA_DEADLINE_WARNING_DAYS = 365
    }
}

