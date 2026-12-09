package com.rrajath.grove.ui

import android.content.Context
import android.content.Intent
import androidx.core.net.toUri
import com.rrajath.grove.GroveApplication
import com.rrajath.grove.MainActivity
import com.rrajath.grove.attachlib.attach.AttachmentHost
import com.rrajath.grove.attachlib.attach.FileRewrite
import com.rrajath.grove.attachlib.attach.FollowAction
import com.rrajath.grove.clock.ClockActionReceiver
import com.rrajath.grove.clock.toRunningClocks
import com.rrajath.grove.coredata.data.GroveDatabase
import com.rrajath.grove.coremodel.clock.RunningClock
import com.rrajath.grove.coremodel.search.NoteMeta
import com.rrajath.grove.coremodel.settings.SettingsSource
import com.rrajath.grove.coremodel.settings.ThemePreference
import com.rrajath.grove.coreorg.org.OrgKeywords
import com.rrajath.grove.coreorg.vault.Vault
import com.rrajath.grove.icon.AppIconManager
import com.rrajath.grove.orgeditorui.ui.components.PlanningDatesHost
import com.rrajath.grove.widgetfeature.widget.WidgetClockAction
import com.rrajath.grove.widgetfeature.widget.WidgetHost
import com.rrajath.grove.widgetfeature.widget.WidgetSavedSearch
import com.rrajath.grove.widgetfeature.widget.WidgetSearchPort
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import java.time.LocalDateTime

/**
 * `:app`'s implementation of the widget feature's host port. Android components
 * in `:feature-widget` cast the application to [WidgetHost]; [GroveApplication]
 * delegates its overrides here so the feature module never sees app-only types.
 */
class AppWidgetHost(private val app: GroveApplication) : WidgetHost,
    AttachmentHost by app,
    PlanningDatesHost by app {

    override val settings: SettingsSource get() = app.settingsRepository
    override val database: GroveDatabase get() = app.database
    override val keywords: StateFlow<OrgKeywords> get() = app.keywords
    override val savedSearches: Flow<List<WidgetSavedSearch>> = app.searchRepository.savedSearches.map { list ->
        list.map { WidgetSavedSearch(it.id, it.name, it.query) }
    }
    override val systemNightMode: StateFlow<Boolean> get() = app.systemNightMode
    override val runningClocks: Flow<List<RunningClock>> = app.runningClockRows.map { it.toRunningClocks() }
    override val vault: StateFlow<Vault?> get() = app.vault
    override val appScope: CoroutineScope get() = app.appScope
    override val search: WidgetSearchPort = AppWidgetSearch(app)
    override val notificationMarkColor: StateFlow<Int> get() = app.notificationMarkColor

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
        app.clockService.startSeconds.displayStart(clock.start, clock.fileName)

    override fun widgetIconRes(syncWithTheme: Boolean, theme: ThemePreference): Int =
        AppIconManager.mipmapRes(syncWithTheme, theme)

    override suspend fun newOrgId(): String = app.orgIdAllocator.next()

    override suspend fun reindexNow(fileName: String, text: String) = app.reindexNow(fileName, text)

    override fun requestSyncReindex(fileName: String, text: String, reason: String) =
        app.syncManager.requestReindex(fileName, text, reason)

    override suspend fun filesArchived(rewrites: List<FileRewrite>) =
        app.attachmentFollow.filesRewritten(rewrites, FollowAction.Archived)
}

/**
 * The widget's saved-search pipeline over the app's own Search screen code. The
 * feature module only receives the ranked [NoteMeta] rows.
 */
private class AppWidgetSearch(private val app: GroveApplication) : WidgetSearchPort {

    override suspend fun run(query: String, defaultPriority: Char?): List<NoteMeta> =
        widgetSearchResults(app, query, defaultPriority)

    override fun results(query: String): Flow<List<NoteMeta>> =
        widgetSearchFlow(app, query)
}
