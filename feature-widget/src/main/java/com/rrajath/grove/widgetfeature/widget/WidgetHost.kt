package com.rrajath.grove.widgetfeature.widget

import android.content.Context
import android.content.Intent
import androidx.compose.runtime.staticCompositionLocalOf
import com.rrajath.grove.attachlib.attach.AttachmentHost
import com.rrajath.grove.attachlib.attach.FileRewrite
import com.rrajath.grove.coreorg.clock.RunningClock
import com.rrajath.grove.coremodel.search.NoteMeta
import com.rrajath.grove.coremodel.settings.SettingsSource
import com.rrajath.grove.coremodel.settings.ThemePreference
import com.rrajath.grove.coreorg.org.OrgKeywords
import com.rrajath.grove.coreorg.vault.Vault
import com.rrajath.grove.orgeditorui.ui.components.PlanningDatesHost
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import java.time.LocalDateTime

/** A saved search as the widget picker sees it. */
data class WidgetSavedSearch(val id: String, val name: String, val query: String)

/** The Clock widget's headless actions, matching `:app`'s `ClockActionReceiver`. */
enum class WidgetClockAction { CLOCK_OUT, CANCEL }

/**
 * The saved-search pipeline the Agenda widget runs. `:app` implements this over
 * its own `QueryMatcher`/`SearchResultOrder`; the feature module only sees
 * already-ranked [NoteMeta] rows.
 */
interface WidgetSearchPort {
    /** [query]'s matching headings in the Search screen's order. */
    suspend fun run(query: String, defaultPriority: Char?): List<NoteMeta>

    /** [run], re-run on every index or keyword change. */
    fun results(query: String): Flow<List<NoteMeta>>
}

/**
 * The app-owned services the widgets read. Android components cannot take
 * constructor injection, so they cast `applicationContext` to this interface;
 * Compose activities are additionally handed the host through [LocalWidgetHost].
 * `:app` implements it over `GroveApplication` (see `ui/AppWidgetHost`); nothing
 * in this module refers to the application class itself.
 */
interface WidgetHost : AttachmentHost, PlanningDatesHost {
    val settings: SettingsSource
    val keywords: StateFlow<OrgKeywords>
    val savedSearches: Flow<List<WidgetSavedSearch>>
    val systemNightMode: StateFlow<Boolean>
    val runningClocks: Flow<List<RunningClock>>
    val vault: StateFlow<Vault?>
    val appScope: CoroutineScope
    val search: WidgetSearchPort

    /** Rows the ledger keeps in memory, already mapped out of the Room index. */
    val plannedNotes: Flow<List<NoteMeta>>

    /** A cold-start snapshot for the first widget frame. */
    suspend fun plannedNotesNow(): List<NoteMeta>

    /**
     * Marks a ledger row done (or advances its keyword-less repeater) under the
     * vault write lock. Implemented in `:app` so the widget does not link to the
     * task editor's archive policy.
     */
    suspend fun markLedgerRowDone(
        fileName: String,
        lineIndex: Int,
        title: String?,
        planningKind: String?,
        activeDate: String?,
    ): LedgerDoneWrite?

    /** An intent that opens the app's home screen. */
    fun mainIntent(): Intent

    /** An intent that opens [uri] inside the app (a `bloom://` deep link). */
    fun mainIntent(uri: String): Intent

    fun clockActionIntent(context: Context, action: WidgetClockAction, clock: RunningClock): Intent

    /** Where a live timer counts from (see `ClockStartSeconds.displayStart`). */
    fun displayStart(clock: RunningClock): LocalDateTime

    /** The launcher icon to draw in the widget header, following "Sync App Icon with Theme". */
    fun widgetIconRes(syncWithTheme: Boolean, theme: ThemePreference): Int

    /** A fresh vault-unique `:ID:`. */
    suspend fun newOrgId(): String

    /** Index [fileName] as [text] now, without waiting on the sync pass. */
    suspend fun reindexNow(fileName: String, text: String)

    /** Queue the normal revision-diffed sync pass for [fileName]. */
    fun requestSyncReindex(fileName: String, text: String, reason: String)

    /** Move attachments after a write archived a heading into another file. */
    suspend fun filesArchived(rewrites: List<FileRewrite>)
}

val LocalWidgetHost = staticCompositionLocalOf<WidgetHost> {
    error("WidgetHost not provided; wrap the widget UI in LocalWidgetHost provides …")
}

/** The host behind [this] application, or null in contexts that aren't the app. */
fun Context.widgetHostOrNull(): WidgetHost? = applicationContext as? WidgetHost
