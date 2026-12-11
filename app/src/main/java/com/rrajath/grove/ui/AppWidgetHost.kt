package com.rrajath.grove.ui

import android.content.Context
import android.content.Intent
import androidx.core.net.toUri
import com.rrajath.grove.attachlib.attach.AttachmentHost
import com.rrajath.grove.di.AppGraph
import com.rrajath.grove.di.HostPortApplication
import com.rrajath.grove.orgeditorui.ui.components.PlanningDatesHost
import com.rrajath.grove.MainActivity
import com.rrajath.grove.attachlib.attach.FileRewrite
import com.rrajath.grove.attachlib.attach.FollowAction
import com.rrajath.grove.clock.ClockActionReceiver
import com.rrajath.grove.clock.toRunningClocks
import com.rrajath.grove.coredata.data.toNoteMeta
import com.rrajath.grove.coreorg.clock.RunningClock
import com.rrajath.grove.coremodel.search.NoteMeta
import com.rrajath.grove.coremodel.settings.SettingsSource
import com.rrajath.grove.coremodel.settings.ThemePreference
import com.rrajath.grove.coreorg.org.OrgKeywords
import com.rrajath.grove.coreorg.vault.Vault
import com.rrajath.grove.icon.AppIconManager
import com.rrajath.grove.widgetfeature.widget.WidgetClockAction
import com.rrajath.grove.widgetfeature.widget.WidgetHost
import com.rrajath.grove.widgetfeature.widget.WidgetSavedSearch
import com.rrajath.grove.widgetfeature.widget.WidgetSearchPort
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withTimeoutOrNull
import java.time.LocalDateTime

/**
 * `:app`'s implementation of the widget feature's host port. Android components
 * in `:feature-widget` cast the application to [WidgetHost]; the application's
 * [com.rrajath.grove.di.HostPortApplication] delegates to this adapter so the
 * feature module never sees app-only types.
 */
class AppWidgetHost(
    private val app: HostPortApplication,
    private val graph: AppGraph,
) : WidgetHost,
    AttachmentHost by app,
    PlanningDatesHost by app {

    override val settings: SettingsSource get() = graph.settingsRepository
    override val keywords: StateFlow<OrgKeywords> get() = graph.keywords
    override val savedSearches: Flow<List<WidgetSavedSearch>> = graph.searchRepository.savedSearches.map { list ->
        list.map { WidgetSavedSearch(it.id, it.name, it.query) }
    }
    override val systemNightMode: StateFlow<Boolean> get() = graph.systemNightMode
    override val runningClocks: Flow<List<RunningClock>> = graph.runningClockRows.map { it.toRunningClocks() }
    override val vault: StateFlow<Vault?> get() = graph.vault
    override val appScope: CoroutineScope get() = graph.appScope
    override val search: WidgetSearchPort = AppWidgetSearch(graph)
    override val plannedNotes: Flow<List<NoteMeta>> = graph.database.indexDao().plannedNotes().map { rows ->
        rows.map { it.toNoteMeta() }
    }

    override suspend fun plannedNotesNow(): List<NoteMeta> = graph.database.indexDao().plannedNotes().first().map { it.toNoteMeta() }

    override suspend fun markLedgerRowDone(
        fileName: String,
        lineIndex: Int,
        title: String?,
        planningKind: String?,
        activeDate: String?,
    ): com.rrajath.grove.widgetfeature.widget.LedgerDoneWrite? {
        val vault = withTimeoutOrNull(5_000) { graph.vault.filterNotNull().first() } ?: return null
        return com.rrajath.grove.ui.markLedgerRowDone(
            vault = vault,
            fileName = fileName,
            lineIndex = lineIndex,
            title = title,
            planningKind = planningKind,
            activeDate = activeDate,
            settings = graph.settingsRepository,
        )
    }

    override fun mainIntent(): Intent = Intent(app, MainActivity::class.java)

    override fun mainIntent(uri: String): Intent =
        Intent(Intent.ACTION_VIEW, uri.toUri()).setClass(app, MainActivity::class.java)

    override fun clockActionIntent(context: Context, action: WidgetClockAction, clock: RunningClock): Intent =
        ClockActionReceiver.intent(
            context,
            when (action) {
                WidgetClockAction.CLOCK_OUT -> ClockActionReceiver.ACTION_CLOCK_OUT
                WidgetClockAction.CANCEL -> ClockActionReceiver.ACTION_CANCEL
            },
            clock,
        )

    override fun displayStart(clock: RunningClock): LocalDateTime =
        graph.clockService.startSeconds.displayStart(clock.start, clock.fileName)

    override fun widgetIconRes(syncWithTheme: Boolean, theme: ThemePreference): Int =
        AppIconManager.mipmapRes(syncWithTheme, theme)

    override suspend fun newOrgId(): String = graph.orgIdAllocator.next()

    override suspend fun reindexNow(fileName: String, text: String) = graph.reindexNow(fileName, text)

    override fun requestSyncReindex(fileName: String, text: String, reason: String) =
        graph.syncManager.requestReindex(fileName, text, reason)

    override suspend fun filesArchived(rewrites: List<FileRewrite>) =
        graph.attachmentFollow.filesRewritten(rewrites, FollowAction.Archived)
}

/**
 * The widget's saved-search pipeline over the app's own Search screen code. The
 * feature module only receives the ranked [NoteMeta] rows.
 */
private class AppWidgetSearch(private val app: AppGraph) : WidgetSearchPort {

    override suspend fun run(query: String, defaultPriority: Char?): List<NoteMeta> =
        widgetSearchResults(app, query, defaultPriority)

    override fun results(query: String): Flow<List<NoteMeta>> =
        widgetSearchFlow(app, query)
}
