package com.rrajath.grove.startup

import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import com.rrajath.grove.GroveApplication
import com.rrajath.grove.StartupTasks
import com.rrajath.grove.icon.AppIconManager
import com.rrajath.grove.icon.NotificationAppearance
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** Process-level collectors and the foreground/background observer. */
internal class AppLifecycleStartup(private val app: GroveApplication) {

    fun startCollectors() {
        with(StartupTasks) { app.appScope.collectDateLocaleOverrides(app.settingsRepository) }
        retintOnThemeChange()
        app.appScope.launch { app.graph.collectVaultChanges() }
    }

    /**
     * Notifications bake in their color at post time, so a theme switch would
     * otherwise leave everything already in the shade wearing the previous
     * theme's mark. Reads settings directly (not `notificationMarkColor`) since
     * that flow is eagerly seeded before settings load.
     */
    private fun retintOnThemeChange() {
        app.appScope.launch {
            app.resolvedSettingsTheme
                .map { (s, theme) -> AppIconManager.markColor(s.syncAppIconWithTheme, theme) }
                .distinctUntilChanged()
                .drop(1)
                .collect { NotificationAppearance.retintActive(app) }
        }
    }

    fun observeProcess() {
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                app.appScope.launch {
                    app.syncManager.onAppForeground(app.settingsRepository.settings.first().syncMode)
                }
                // The app may have been closed across the backup interval.
                app.appScope.launch { app.autoBackupManager.backupIfDue() }
                // Back from system Settings (or anywhere) with exact-alarm access
                // changed: re-arm so existing alarms switch exact/inexact.
                app.appScope.launch { app.exactAlarmAccessWatcher.check() }
                // The clock notification may have been swiped away (Android 14+
                // allows it even while ongoing) with nothing since to put it back.
                app.appScope.launch { app.clockSurfaces.refresh() }
                // Attachments may have changed while we were away; re-check them.
                if (app.graph.attachmentStatusCacheInitialized) {
                    app.fileStore.value?.dropRawSnapshots()
                    app.attachmentStatusCache.clear()
                }
            }

            override fun onStop(owner: LifecycleOwner) {
                app.appScope.launch {
                    app.syncManager.onAppBackground(app.settingsRepository.settings.first().syncMode)
                }
                // Catch a due interval before the process may be killed.
                app.appScope.launch { app.autoBackupManager.backupIfDue() }
            }
        })
    }
}
