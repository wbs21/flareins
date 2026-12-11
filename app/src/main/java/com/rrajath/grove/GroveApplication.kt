package com.rrajath.grove

import android.app.NotificationManager
import android.content.ComponentCallbacks2
import android.content.res.Configuration
import android.os.Build
import android.text.format.DateFormat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.glance.appwidget.updateAll
import coil3.SingletonImageLoader
import com.rrajath.grove.coreui.ui.theme.isNightMode
import com.rrajath.grove.di.AppGraph
import com.rrajath.grove.di.HostPortApplication
import com.rrajath.grove.notesfeature.ui.home.clearNoteThumbnailCache
import com.rrajath.grove.notesfeature.ui.notes.clearReaderImageCache
import com.rrajath.grove.startup.StartupCoordinator
import com.rrajath.grove.widgetfeature.widget.ClockWidget
import com.rrajath.grove.widgetfeature.widget.LedgerWidget
import kotlinx.coroutines.launch

/**
 * The Android entry point, kept intentionally thin:
 *
 * - [graph] owns every process-wide singleton (see [AppGraph]);
 * - [startupCoordinator] owns the cold-start sequencing (see [StartupCoordinator]);
 * - [HostPortApplication] adapts the graph to the host ports (`AttachmentHost`,
 *   `PlanningDatesHost`, `TaskEditorAppPort`, `WidgetHost`) that modules cast
 *   the application to.
 *
 * This class only performs framework lifecycle work: process start, cache
 * trimming, configuration changes and removal of retired OS surfaces.
 *
 * `open` only so a Robolectric unit test can subclass it with a no-op
 * [onCreate] (`testing.TestGroveApplication`); production has exactly one
 * instance, created by the framework.
 */
open class GroveApplication : HostPortApplication() {

    /** The composition root. Everything stateful lives here, not on the Application. */
    override val graph: AppGraph by lazy(LazyThreadSafetyMode.NONE) { AppGraph(this) }

    private val startupCoordinator by lazy(LazyThreadSafetyMode.NONE) { StartupCoordinator(this) }

    // ---- Lifecycle ----

    /** What the widgets and ongoing notifications were last drawn with. */
    private var surfaceConfig: SurfaceConfig? = null

    override fun onCreate() {
        super.onCreate()
        surfaceConfig = SurfaceConfig.of(resources.configuration)

        // Warm the notification tint before anything can post a notification.
        notificationMarkColor

        // Remove the retired Capture feature's OS surfaces from an upgraded
        // install: its ongoing notification/channel and dynamic launcher
        // shortcuts would otherwise keep pointing at a route that no longer exists.
        removeLegacyCaptureSurfaces()

        // Reader-facing dates follow the device locale's word order (or English when chosen).
        // Robolectric runs `onCreate` for tests that need the real Application type.
        // Its ICU best-pattern resolver abbreviates weekdays/months differently from
        // the JVM fallback the date tests assert, and [LocalDates.bestPattern] is
        // process-wide, so setting it there leaks into later plain-JVM test classes.
        // Real devices (any non-Robolectric fingerprint) still get CLDR word order.
        // i18n: JVM name, not user-visible
        if (System.getProperty("java.vm.name") == "Dalvik") {
            com.rrajath.grove.coreorg.org.LocalDates.bestPattern = { locale, skeleton ->
                DateFormat.getBestDateTimePattern(locale, skeleton)
            }
        }

        startupCoordinator.start()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        // UI_HIDDEN and RUNNING_MODERATE are routine; keep caches warm for those
        // so returning to a note does not blink back through decoding.
        when (level) {
            ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW,
            ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL,
            ComponentCallbacks2.TRIM_MEMORY_MODERATE,
            ComponentCallbacks2.TRIM_MEMORY_COMPLETE,
            -> clearImageCaches()
            // Routine levels where the caches are worth keeping warm.
            ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE,
            ComponentCallbacks2.TRIM_MEMORY_BACKGROUND,
            ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN,
            -> Unit
        }
    }

    override fun onLowMemory() {
        super.onLowMemory()
        clearImageCaches()
    }

    private fun clearImageCaches() {
        clearReaderImageCache()
        clearNoteThumbnailCache()
        runCatching { SingletonImageLoader.get(this).memoryCache?.clear() }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        systemNightMode.value = newConfig.isNightMode()
        val config = SurfaceConfig.of(newConfig)
        if (config == surfaceConfig) return
        surfaceConfig = config
        // Widgets resolve colors, strings and direction when drawn, and so does the
        // clock notification: a live widget session recomposes on its own for night
        // mode, but nothing redraws any of them for a new language or direction
        // (MainActivity handles both changes itself).
        appScope.launch {
            LedgerWidget().updateAll(this@GroveApplication)
            ClockWidget().updateAll(this@GroveApplication)
            clockSurfaces.refresh()
        }
    }

    private fun removeLegacyCaptureSurfaces() {
        runCatching {
            val nm = getSystemService(NotificationManager::class.java)
            nm.cancel(LEGACY_CAPTURE_NOTIFICATION_ID)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                nm.deleteNotificationChannel(LEGACY_CAPTURE_CHANNEL_ID)
            }
        }
        runCatching { ShortcutManagerCompat.removeAllDynamicShortcuts(this) }
    }

    private companion object {
        /** Notification id/channel used by the removed Capture notification. */
        const val LEGACY_CAPTURE_NOTIFICATION_ID = 200
        const val LEGACY_CAPTURE_CHANNEL_ID = "capture-shortcut"
    }
}
