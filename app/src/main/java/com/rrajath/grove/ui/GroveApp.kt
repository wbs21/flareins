package com.rrajath.grove.ui

import androidx.compose.foundation.background
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.rrajath.grove.GroveApplication
import com.rrajath.grove.capture.ShortcutSyncer
import com.rrajath.grove.icon.AppIconManager
import com.rrajath.grove.attachui.ui.attach.LocalAttachmentHost
import com.rrajath.grove.orgeditorui.ui.components.LocalPlanningDatesHost
import com.rrajath.grove.coreui.ui.theme.ContentFontScale
import com.rrajath.grove.coreui.ui.theme.GroveTheme
import com.rrajath.grove.coreui.ui.theme.resolveForSystem
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

@Composable
fun GroveApp(
    deepLinkIntent: android.content.Intent? = null,
    /** Called with the pending [deepLinkIntent] once it has been navigated, so
     *  the host Activity can drop it and it never re-fires on a later
     *  recreation. The Activity ignores the call if a newer Intent has since
     *  arrived. */
    onDeepLinkConsumed: (android.content.Intent) -> Unit = {},
    viewModel: AppViewModel = viewModel(factory = AppViewModel.Factory),
) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    // Wait for the first DataStore emission so theme and start destination don't flash.
    val loaded = settings ?: return
    val context = androidx.compose.ui.platform.LocalContext.current
    val app = context.applicationContext as GroveApplication
    // Switching the enabled launcher alias closes the app's task, so defer it
    // until the app goes to the background (ON_STOP) instead of applying it live.
    val syncIcon by rememberUpdatedState(loaded.syncAppIconWithTheme)
    // Resolved against the phone's light/dark state, so in System mode the
    // alias switched at ON_STOP matches whatever the app was showing.
    val activeTheme = loaded.themeSelection.resolveForSystem()
    val iconTheme by rememberUpdatedState(activeTheme)
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                app.appScope.launch {
                    // Off the main thread: applyIcon does synchronous Binder IPC
                    // and ON_STOP runs on the main thread (PERFORMANCE_AUDIT #5).
                    // Runs before the shortcut re-sync, which binds shortcuts to
                    // whichever alias applyIcon enables.
                    AppIconManager.applyIcon(context, syncIcon, iconTheme)
                    // Dynamic shortcuts published while the old alias was still
                    // enabled are now stranded on it; republish against whichever
                    // alias applyIcon just switched to.
                    val templates = app.templatesRepository.templates.first()
                    ShortcutSyncer.sync(app, templates, iconTheme, syncIcon)
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    GroveTheme(theme = activeTheme) {
        // App-wide text-size baseline: scales every sp-sized text under one lever.
        // The per-mode read/edit levers nest inside this and compound on top.
        ContentFontScale(loaded.appFontSize) {
            // The shared libraries reach app-owned services (attachment store
            // and caches, planning-date queries) through these locals instead
            // of casting the application context.
            CompositionLocalProvider(
                LocalAttachmentHost provides app,
                LocalPlanningDatesHost provides app,
            ) {
                CaptureHostProvider {
                    GroveNavigation(loaded, viewModel, deepLinkIntent, onDeepLinkConsumed)
                }
            }
        }
    }
}
