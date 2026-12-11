package com.rrajath.grove.ui.agenda

import androidx.lifecycle.ViewModelProvider
import com.rrajath.grove.GroveApplication
import com.rrajath.grove.agendafeature.host.AgendaHost
import com.rrajath.grove.agendafeature.ui.agenda.AgendaViewModel
import com.rrajath.grove.ui.factory

/**
 * The app-owned services behind [AgendaHost]. `:app` implements the port here so
 * `:feature-agenda` never reads `GroveApplication` or `SettingsRepository`.
 */
internal class AppAgendaHost(private val app: GroveApplication) : AgendaHost {
    override val settings get() = app.settingsRepository
    override val keywords get() = app.keywords
    override val index get() = RoomAgendaIndex(app.database)
    override val vault get() = app.vault
    override val sync get() = app.syncManager
    override val dispatchers get() = app.dispatchers
    override val clock get() = app.agendaClock
    override val attachFollow get() = app.attachmentFollow
}

/**
 * Builds [AgendaViewModel] from the app's [AgendaHost]. Kept in `:app` (not the
 * feature module) because only the host knows the application-scoped services.
 */
val AgendaViewModelFactory: ViewModelProvider.Factory = factory { app ->
    val host = app.agendaHost
    AgendaViewModel(
        settings = host.settings,
        keywordsFlow = host.keywords,
        index = host.index,
        vaultFlow = host.vault,
        sync = host.sync,
        dispatchers = host.dispatchers,
        clock = host.clock,
        attachFollow = host.attachFollow,
    )
}
