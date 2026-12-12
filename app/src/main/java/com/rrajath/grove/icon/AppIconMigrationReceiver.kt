package com.rrajath.grove.icon

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.rrajath.grove.GroveApplication
import com.rrajath.grove.coreui.ui.theme.resolveFor
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Re-applies the launcher icon after an APK update.
 *
 * Renaming the themed activity-alias components drops their PackageManager
 * enabled state. A user who had "Sync App Icon with Theme" enabled may have
 * `.IconDefault` disabled, so without this the launcher could have no entry
 * until the app was opened and backgrounded. `MY_PACKAGE_REPLACED` runs in the
 * updated process before the user needs the launcher.
 */
class AppIconMigrationReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val app = context.applicationContext as? GroveApplication ?: return
        val pending = goAsync()
        app.appScope.launch {
            try {
                val settings = app.settingsRepository.settings.first()
                AppIconManager.applyIcon(
                    context,
                    settings.syncAppIconWithTheme,
                    settings.themeSelection.resolveFor(context.resources.configuration),
                )
            } finally {
                pending.finish()
            }
        }
    }
}
