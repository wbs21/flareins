package com.rrajath.grove.widgetfeature.widget

import android.util.Log
import com.rrajath.grove.coremodel.search.NoteMeta
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow

private const val TAG = "GroveWidget" // i18n: log tag

/**
 * The Agenda widget's saved-search view: the same query pipeline the Search
 * screen runs for a saved search, behind the [WidgetSearchPort] port so this module
 * doesn't depend on the app's search engine. The app implementation reuses
 * `QueryMatcher`/`SearchResultOrder`.
 */
internal object WidgetSearch {

    /** [rawQuery]'s matching headings in the Search screen's order. */
    suspend fun run(host: WidgetHost, rawQuery: String, defaultPriority: Char?): List<NoteMeta> =
        host.search.run(rawQuery, defaultPriority)

    /**
     * [run], degrading to no results instead of failing: same reasoning as the
     * agenda view's bucketing guard, an exception here would otherwise leave
     * the whole widget on the host's "Can't show content" placeholder.
     */
    suspend fun runSafely(host: WidgetHost, rawQuery: String, defaultPriority: Char?): List<NoteMeta> =
        try {
            run(host, rawQuery, defaultPriority)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "saved search failed; showing no results: $rawQuery", e)
            emptyList()
        }

    /**
     * [runSafely], re-run on every index write (so a mark-done, a sync, or an in-app
     * edit reaches a live widget session on its own, like the agenda view's
     * `plannedNotes()` collection) and whenever the keywords or the default
     * priority (which change what the query means) change.
     */
    fun results(host: WidgetHost, rawQuery: String): Flow<List<NoteMeta>> =
        host.search.results(rawQuery)
}
