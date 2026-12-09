package com.rrajath.grove.ui.nav

import java.net.URLEncoder

/**
 * Navigation route table (CLAUDE.md / PRD §13). Pure Kotlin so the builders are
 * JVM-unit-testable. IDs are URL-encoded because notebook ids are file names.
 */
object Routes {
    const val ONBOARDING = "onboarding"
    /**
     * FlareIns' top-level home: a task agenda and a notes list behind one
     * top-bar segmented control. This is the app's start destination.
     */
    const val HOME = "home"
    /** [clockIn] (`true`) starts a clock-in on the heading once Read mode shows it (reminder Clock in).
     *  [revealLine] is a 0-based body line index to scroll to and briefly highlight (Search text match). */
    const val NOTE = "note/{noteId}?mode={mode}&isNew={isNew}&clockIn={clockIn}&revealLine={revealLine}&focus={focus}&titleFirst={titleFirst}"
    /**
     * Obsidian Markdown note. [path] is vault-relative under notes/ and
     * URL-encoded; mode is `read` or `edit`. Kept separate from [NOTE], which
     * addresses the Org task documents.
     */
    const val MD_NOTE = "md/{path}?mode={mode}&isNew={isNew}"
    /** One check-in project: [file] is its file name under `checkins/`. */
    const val CHECKIN = "checkin/{file}"
    /** Full-screen accounting statistics. */
    const val ACCOUNT_STATS = "account/stats"
    const val CAPTURE = "capture"
    const val CAPTURE_TEMPLATE = "capture/{templateId}"
    const val SEARCH = "search?q={q}&notebook={notebook}"
    /** FlareIns Markdown note search, separate from Bloom's Org task search. */
    const val NOTES_SEARCH = "notes-search?q={q}"
    const val AGENDA = "agenda"
    const val SETTINGS = "settings"
    /** Notes-only LAN sync: pairing, transfer, conflicts and recovery. */
    const val SETTINGS_NOTES_SYNC = "settings/notes-sync"
    const val SETTINGS_VAULT_BACKUP = "settings/vault-backup"
    const val SETTINGS_APPEARANCE = "settings/appearance"
    const val SETTINGS_CAPTURE_TEMPLATES = "settings/templates"
    const val SETTINGS_REMINDERS = "settings/reminders"
    /**
     * Full-screen image viewer (attachments 1h): [path] is the image's vault
     * path, [title] the filename shown in the top chrome.
     */
    const val ATTACHMENT_VIEWER = "attachment/view?path={path}&title={title}"
    const val TEMPLATE_EDIT = "template/{templateId}"
    /**
     * Tapping a reminder notification's *body*: the heading is identified by its
     * composite key, which has to be resolved against the vault to get a line
     * index, so it lands here first and is then handed off to NOTE in read mode.
     * (The "Reschedule" action does not come through here; it opens
     * `RescheduleActivity` in its own task instead of entering the app.)
     * [clockIn] is set by the reminder's Clock in action when another clock
     * runs, and carried on to NOTE.
     */
    const val REMINDER = "reminder/{fileName}?headingPath={headingPath}&level={level}&clockIn={clockIn}"

    /** Sentinel templateId that opens the editor in create mode. */
    const val NEW_TEMPLATE_ID = "new"

    /**
     * Percent-encode a route segment/arg so it survives `NavDeepLink`'s decoding.
     * `URLEncoder` alone encodes a space as `+`, but androidx.navigation decodes
     * path args via `Uri.decode` and query args via `Uri.getQueryParameters`;
     * neither undoes `+`→space, so `"Buy milk"` would round-trip as `"Buy+milk"`
     * and break exact-string matching (e.g. reminder reschedule deep links,
     * multi-word note ids, search queries). Emitting `%20` for spaces round-trips
     * correctly through `Uri.decode` while keeping this object pure-JVM testable
     * (no `android.net.Uri` dependency). Every other char `URLEncoder` escapes as
     * `%XX` already round-trips through `Uri.decode` unchanged.
     */
    fun encode(id: String): String = URLEncoder.encode(id, "UTF-8").replace("+", "%20")

    fun note(
        noteId: String,
        mode: String = "read",
        isNew: Boolean = false,
        clockIn: Boolean = false,
        revealLine: Int? = null,
        focus: Boolean = false,
        titleFirst: Boolean = false,
    ) = "note/${encode(noteId)}?mode=$mode&isNew=$isNew" +
        (if (clockIn) "&clockIn=true" else "") +
        (revealLine?.let { "&revealLine=$it" } ?: "") +
        (if (focus) "&focus=true" else "") +
        (if (titleFirst) "&titleFirst=true" else "")

    fun checkin(fileName: String) = "checkin/${encode(fileName)}"

    fun mdNote(path: String, edit: Boolean = false, isNew: Boolean = false) =
        // i18n: navigation route, never translate
        "md/${encode(path)}?mode=${if (edit) "edit" else "read"}&isNew=$isNew"
    fun capture(templateId: String? = null) =
        if (templateId == null) CAPTURE else "capture/${encode(templateId)}"
    fun templateEdit(templateId: String) = "template/${encode(templateId)}"
    /** [notebook] pins the search's notebook facet to one file; null searches the whole vault. */
    fun search(query: String? = null, notebook: String? = null) =
        "search?q=" + (if (query.isNullOrBlank()) "" else encode(query)) +
                (if (notebook.isNullOrBlank()) "" else "&notebook=${encode(notebook)}")
    fun notesSearch(query: String? = null) =
        "notes-search?q=" + (if (query.isNullOrBlank()) "" else encode(query))
    fun reminder(fileName: String, headingPath: String, level: Int) =
        "reminder/${encode(fileName)}?headingPath=${encode(headingPath)}&level=$level"
    fun attachmentViewer(path: String, title: String) =
        "attachment/view?path=${encode(path)}&title=${encode(title)}"
    /** NavHost pattern for a settings page with an optional `highlight` argument. */
    fun settingsPagePattern(route: String) = "$route?highlight={highlight}"
}
