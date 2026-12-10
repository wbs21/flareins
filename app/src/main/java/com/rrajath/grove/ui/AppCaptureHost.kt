package com.rrajath.grove.ui

import com.rrajath.grove.GroveApplication
import com.rrajath.grove.attachlib.attach.AttachDirMoves
import com.rrajath.grove.capture.ShortcutSyncer
import com.rrajath.grove.capturefeature.capture.CaptureTemplate
import com.rrajath.grove.capturefeature.capture.SharedPayload
import com.rrajath.grove.capturefeature.capture.TemplatesRepository
import com.rrajath.grove.capturefeature.host.CaptureHost
import com.rrajath.grove.clock.asTaskEditorClock
import com.rrajath.grove.coredata.data.GroveDatabase
import com.rrajath.grove.coremodel.AppDispatchers
import com.rrajath.grove.coremodel.settings.SettingsSource
import com.rrajath.grove.coremodel.sync.SyncTrigger
import com.rrajath.grove.coreorg.org.OrgKeywords
import com.rrajath.grove.coreorg.vault.Vault
import com.rrajath.grove.coreui.ui.theme.resolveFor
import com.rrajath.grove.taskeditor.port.TaskEditorAttachEnvironment
import com.rrajath.grove.taskeditor.port.TaskEditorClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first

/** The app-owned services behind [CaptureHost]. */
internal class AppCaptureHost(private val app: GroveApplication) : CaptureHost {
    override val templatesRepository: TemplatesRepository get() = app.templatesRepository
    override val database: GroveDatabase get() = app.database
    override val sync: SyncTrigger get() = app.syncManager
    override val vault: StateFlow<Vault?> get() = app.vault
    override val settings: SettingsSource get() = app.settingsRepository
    override val dispatchers: AppDispatchers get() = app.dispatchers
    override val keywords: StateFlow<OrgKeywords> get() = app.keywords
    override val pendingShare: MutableStateFlow<SharedPayload?> get() = app.pendingShare
    private val taskEditorClock: TaskEditorClock by lazy { app.clockService.asTaskEditorClock() }
    private val taskEditorAttachEnvironment: TaskEditorAttachEnvironment by lazy {
        AppTaskEditorAttachEnvironment(app)
    }

    override val clock: TaskEditorClock get() = taskEditorClock
    override val attachDirMoves: AttachDirMoves get() = app.attachDirMoves
    override val attachEnvironment: TaskEditorAttachEnvironment get() = taskEditorAttachEnvironment

    override suspend fun claimOrgIds(provisional: List<String>): List<String> =
        app.orgIdAllocator.claim(provisional)

    override suspend fun newOrgId(): String = app.orgIdAllocator.next()

    override suspend fun pinShortcut(template: CaptureTemplate): Boolean {
        val settings = app.settingsRepository.settings.first()
        return ShortcutSyncer.requestPin(
            app,
            template,
            settings.themeSelection.resolveFor(app.resources.configuration),
            settings.syncAppIconWithTheme,
        )
    }
}
