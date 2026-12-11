package com.rrajath.grove.startup

import com.rrajath.grove.GroveApplication

/**
 * Owns cold-start ordering. [GroveApplication.onCreate] only calls [start];
 * the launch order below is the startup contract:
 *
 * 1. locale overrides and process-level collectors,
 * 2. notes index reconcile and the keyword-gated sync attach,
 * 3. reminder/clock reconciliation and digest scheduling,
 * 4. automatic backup and the foreground/background observer.
 */
internal class StartupCoordinator(private val app: GroveApplication) {

    private val lifecycle = AppLifecycleStartup(app)
    private val widgets = WidgetStartup(app)
    private val notes = NotesStartup(app)
    private val reminders = ReminderStartup(app)

    fun start() {
        lifecycle.startCollectors()
        widgets.start()
        notes.start()
        reminders.start()
        app.autoBackupManager.start()
        lifecycle.observeProcess()
    }

    companion object {
        internal const val LEGACY_IGNORE_FILE_NAME = ".orgzlyignore"
    }
}
