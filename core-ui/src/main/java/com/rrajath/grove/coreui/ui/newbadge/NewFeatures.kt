package com.rrajath.grove.coreui.ui.newbadge

/**
 * One newly-shipped part of the app that should carry a "NEW" badge on every
 * navigational element leading to it, until the user reaches it.
 *
 * The badge shows only for installs that were already on an *older* build than
 * [since] — i.e. app updates, never fresh installs (see [NewBadgeState]).
 *
 * @param id stable identifier; also the token stored in
 *   [com.rrajath.grove.coremodel.settings.GroveSettings.seenNewFeatures].
 * @param since the `versionCode` this feature shipped in (the numeric form of
 *   `versionName`, `MAJOR*10000 + MINOR*100 + PATCH` — see CHANGELOG.md).
 * @param anchors every anchor key that should show the badge (drawer item,
 *   settings row, the destination itself, …).
 * @param destination the anchor whose appearance on screen retires the feature:
 *   once the user reaches it, the badge clears from every anchor at once.
 */
data class NewFeature(
    val id: String,
    val since: Int,
    val anchors: Set<String>,
    val destination: String,
)

/**
 * Anchor keys a [NewDot] can attach to. Plain strings so any composable — even
 * a deep one that knows nothing about the feature registry — can render a dot
 * for one.
 */
object NewAnchors {
    const val DRAWER_SETTINGS = "drawer.settings"

    /** The search field at the top of the Settings hub. */

    /** The Settings hub row leading to the Look and Feel page. */
    const val SETTINGS_APPEARANCE = "settings.appearance"

    /** The "Theme" picker block inside Settings § Look and Feel. */
    const val SETTINGS_APPEARANCE_THEME = "settings.appearance.theme"

    /** The app-wide "Text size" block inside Settings § Look and Feel. */
    const val SETTINGS_APPEARANCE_TEXT_SIZE = "settings.appearance.textSize"

    /** The "Date language" dropdown inside Settings § Look and Feel. */
    const val SETTINGS_APPEARANCE_DATE_LANGUAGE = "settings.appearance.dateLanguage"

    /** The Settings hub row leading to the Notes page. */

    /** The "Timestamp date language" dropdown inside Settings § Notes. */

    /** The "New note cursor" row inside Settings § Notes. */

    /** The "Auto-save notes" toggle inside Settings § Notes. */

    /** The "Auto-capitalize headings" toggle inside Settings § Notes. */

    /** The "Highlight current line" toggle inside Settings § Notes. */

    /** The "Show line numbers" toggle inside Settings § Notes. */

    /** The Settings hub row leading to the Backup page. */
    const val SETTINGS_BACKUP = "settings.backup"

    /** The "Back up automatically" toggle inside Settings § Backup. */
    const val SETTINGS_BACKUP_AUTO = "settings.backup.auto"

    /** The Settings hub row leading to the Agenda page. */

    /** The Settings hub row leading to the Clocking page, and that page itself. */

    /** The "Deadline warning" row inside Settings § Agenda. */

    /** The "Start of week" row inside Settings § Agenda. */

    /** The Settings hub row leading to the Reminders page. */
    const val SETTINGS_REMINDERS = "settings.reminders"

    /** The "Notify for tasks without a time" toggle inside Settings § Reminders. */
    const val SETTINGS_REMINDERS_UNTIMED = "settings.reminders.untimed"

    /** The Settings hub row leading to the Widget page. */

    /** The Widget settings page itself (home-screen Agenda ledger widget). */

    /** The "Quick add target" row inside Settings § Widget. */

    /** The note editor's metadata FAB (the "☰" button, bottom-right of the Read
     *  and Edit note screens). A feature reached through it lists this so the
     *  button carries a corner dot until the feature is seen. */
    const val TOPBAR_MENU = "topbar.menu"

    /** The ACTIVE tab in the tabbed planning-dates editor (bare active timestamps / events). */
    const val PLANNING_DATES_ACTIVE = "planningDates.active"

    /** The Delay (SCHEDULED) / Warn before (DEADLINE) row in the planning-dates editor. */
    const val PLANNING_DATES_COOKIE = "planningDates.cookie"

    /** The Outline's `⋮` overflow menu glyph. */

    /** The Outline overflow menu's "View file" item; retired on reaching the whole-file view. */

    /** The Settings hub row leading to the Roam Features page. */

    /** The "Open small files as one note" toggle inside Settings § Roam Features. */

    /** The Settings hub row leading to the Notebooks page. */

    /** The "Ignore list" block inside Settings § Notebooks. */

    /** The Settings hub row leading to the Attachments page. */

    /** The Attachments settings page itself (photo size, default image width). */

    /** The "Attachment tag" row inside Settings § Attachments. */

    /** The editor toolbar's paperclip button. */
    const val EDITOR_ATTACH = "editor.attach"

    /** The attach sheet the paperclip opens; retires the paperclip's dot. */
    const val EDITOR_ATTACH_SHEET = "editor.attach.sheet"


    /** The Search button in the Notebooks screen's bottom dock. */
    const val DOCK_SEARCH = "dock.search"

    /** The Search screen's scope row (Headings / Filenames pills). */
    const val SEARCH_SCOPES = "search.scopes"
}

/**
 * The registry of features that currently carry a NEW badge. Add an entry when a
 * release ships something worth pointing at; drop it a release or two later, once
 * every updating user has had a chance to see it.
 */
// 1.0.0 is a fresh baseline: everything shipped before it is already part of
// the current install, so none of those features should show a NEW badge on a
// fresh 1.0.0 install. New features after the baseline get a higher versionCode.
val NEW_FEATURES: List<NewFeature> = listOf(
    NewFeature(
        // Settings § Look and Feel gained an app-wide "Text size" lever
        // (Small/Medium/Large) that scales every text in the app.
        // `since` is the versionCode of the release that ships it — bump it to
        // match `gradle.properties` versionName when cutting the release.
        id = "app-text-size",
        since = 10000,
        anchors = setOf(
            NewAnchors.TOPBAR_MENU,
            NewAnchors.DRAWER_SETTINGS,
            NewAnchors.SETTINGS_APPEARANCE,
            NewAnchors.SETTINGS_APPEARANCE_TEXT_SIZE,
        ),
        destination = NewAnchors.SETTINGS_APPEARANCE_TEXT_SIZE,
    ),
    NewFeature(
        // Bare active timestamps: a heading can now carry plain `<date>` event
        // stamps (single or a range), managed on the new ACTIVE tab of the
        // planning-dates editor. They show on the agenda, in read mode / outline
        // as a violet dot chip, are searchable with `a.` filters, and fire
        // reminders like SCHEDULED/DEADLINE.
        // `since` is the versionCode of the release that ships it — bump it to
        // match `gradle.properties` versionName when cutting the release.
        id = "bare-active-timestamps",
        since = 10000,
        anchors = setOf(
            NewAnchors.TOPBAR_MENU,
            NewAnchors.PLANNING_DATES_ACTIVE,
        ),
        destination = NewAnchors.PLANNING_DATES_ACTIVE,
    ),
    NewFeature(
        // Settings § Reminders gained a "Notify for tasks without a time" toggle:
        // a separate notification for every SCHEDULED/DEADLINE/active timestamp
        // that lands on a day with no time of day, fired at the reminder time.
        // `since` is the versionCode of the release that ships it — bump it to
        // match `gradle.properties` versionName when cutting the release.
        id = "reminders-notify-untimed",
        since = 10000,
        anchors = setOf(
            NewAnchors.TOPBAR_MENU,
            NewAnchors.DRAWER_SETTINGS,
            NewAnchors.SETTINGS_REMINDERS,
            NewAnchors.SETTINGS_REMINDERS_UNTIMED,
        ),
        destination = NewAnchors.SETTINGS_REMINDERS_UNTIMED,
    ),
    NewFeature(
        // Settings § Look and Feel's theme picker gained FlareIns Light and FlareIns Dark.
        // `since` is the versionCode of the release that ships it: bump it to
        // match `gradle.properties` versionName when cutting the release.
        id = "flareins-themes",
        since = 10000,
        anchors = setOf(
            NewAnchors.TOPBAR_MENU,
            NewAnchors.DRAWER_SETTINGS,
            NewAnchors.SETTINGS_APPEARANCE,
            NewAnchors.SETTINGS_APPEARANCE_THEME,
        ),
        destination = NewAnchors.SETTINGS_APPEARANCE_THEME,
    ),
    NewFeature(
        // Settings § Look and Feel gained a Light/Dark/System theme mode with a
        // light and a dark theme slot. `since` is the versionCode of the release
        // that ships it: bump it to match `gradle.properties` versionName when
        // cutting the release.
        id = "theme-mode",
        since = 10000,
        anchors = setOf(
            NewAnchors.TOPBAR_MENU,
            NewAnchors.DRAWER_SETTINGS,
            NewAnchors.SETTINGS_APPEARANCE,
            NewAnchors.SETTINGS_APPEARANCE_THEME,
        ),
        destination = NewAnchors.SETTINGS_APPEARANCE_THEME,
    ),
    NewFeature(
        // The editor toolbar gained a paperclip that opens the attach sheet:
        // add photos and files to the note, or insert existing attachments.
        // `since` is the versionCode of the release that ships it: bump it to
        // match `gradle.properties` versionName when cutting the release.
        id = "attachments-editor",
        since = 10000,
        anchors = setOf(NewAnchors.EDITOR_ATTACH, NewAnchors.EDITOR_ATTACH_SHEET),
        destination = NewAnchors.EDITOR_ATTACH_SHEET,
    ),
    NewFeature(
        // Settings § Backup gained an Automatic backup group: a settings JSON
        // file kept up to date in a folder the user picks, plus Restore. `since`
        // is the versionCode of the release that ships it: bump it to match
        // `gradle.properties` versionName when cutting the release.
        id = "automatic-backup",
        since = 10000,
        anchors = setOf(
            NewAnchors.TOPBAR_MENU,
            NewAnchors.DRAWER_SETTINGS,
            NewAnchors.SETTINGS_BACKUP,
            NewAnchors.SETTINGS_BACKUP_AUTO,
        ),
        destination = NewAnchors.SETTINGS_BACKUP_AUTO,
    ),
    NewFeature(
        // Search scopes: Headings / Filenames pills under the search field.
        // Seeing the scope row retires the dot. `since` is the versionCode of
        // the release that ships it: bump it to match `gradle.properties`
        // versionName when cutting the release.
        id = "search-scopes",
        since = 10000,
        anchors = setOf(
            NewAnchors.DOCK_SEARCH,
            NewAnchors.SEARCH_SCOPES,
        ),
        destination = NewAnchors.SEARCH_SCOPES,
    ),
    NewFeature(
        // Planning dates: a Delay row on the SCHEDULED tab and a Warn before row
        // on the DEADLINE tab edit the org cookie (-2d, --2d, -3d). Seeing the row
        // retires the dot. `since` is the versionCode of the release that ships
        // it: bump it to match `gradle.properties` versionName when cutting the release.
        id = "planning-dates-cookies",
        since = 10000,
        anchors = setOf(
            NewAnchors.TOPBAR_MENU,
            NewAnchors.PLANNING_DATES_COOKIE,
        ),
        destination = NewAnchors.PLANNING_DATES_COOKIE,
    ),
    NewFeature(
        // Settings § Look and Feel gained a "Date language" dropdown (Phone's
        // locale or English) for UI dates. `since` is the versionCode of the
        // release that ships it: bump it to match `gradle.properties`
        // versionName when cutting the release.
        id = "appearance-date-language",
        since = 10000,
        anchors = setOf(
            NewAnchors.TOPBAR_MENU,
            NewAnchors.DRAWER_SETTINGS,
            NewAnchors.SETTINGS_APPEARANCE,
            NewAnchors.SETTINGS_APPEARANCE_DATE_LANGUAGE,
        ),
        destination = NewAnchors.SETTINGS_APPEARANCE_DATE_LANGUAGE,
    ),
)
