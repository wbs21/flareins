package com.rrajath.grove.capturefeature.host

import androidx.compose.runtime.staticCompositionLocalOf
import com.rrajath.grove.attachlib.attach.AttachDirMoves
import com.rrajath.grove.capturefeature.capture.CaptureTemplate
import com.rrajath.grove.capturefeature.capture.SharedPayload
import com.rrajath.grove.capturefeature.capture.TemplatesRepository
import com.rrajath.grove.coredata.data.GroveDatabase
import com.rrajath.grove.coremodel.AppDispatchers
import com.rrajath.grove.coremodel.settings.SettingsSource
import com.rrajath.grove.coremodel.sync.SyncTrigger
import com.rrajath.grove.coreorg.org.OrgKeywords
import com.rrajath.grove.coreorg.vault.Vault
import com.rrajath.grove.taskeditor.port.TaskEditorAttachEnvironment
import com.rrajath.grove.taskeditor.port.TaskEditorClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * App-owned services the Capture feature reads. `:app` implements this over
 * `GroveApplication`; nothing in this module casts the application context.
 */
interface CaptureHost {
    val templatesRepository: TemplatesRepository
    val database: GroveDatabase
    val sync: SyncTrigger
    val vault: StateFlow<Vault?>
    val settings: SettingsSource
    val dispatchers: AppDispatchers

    /** Org keywords from Settings, used to parse the draft. */
    val keywords: StateFlow<OrgKeywords>

    /** A share that arrived while the app was open, consumed by the next capture. */
    val pendingShare: MutableStateFlow<SharedPayload?>

    /** The draft editor's clock port; null leaves Capture without clock actions. */
    val clock: TaskEditorClock?

    /** Moves attachment dirs after an editor save changed a `:DIR:`. */
    val attachDirMoves: AttachDirMoves

    /** Copy/index/store/config environment the shared attach controller needs. */
    val attachEnvironment: TaskEditorAttachEnvironment

    /** Confirm provisional org IDs against the vault index (see `ProvisionalIds`). */
    suspend fun claimOrgIds(provisional: List<String>): List<String>

    /** A fresh vault-unique `:ID:`. */
    suspend fun newOrgId(): String

    /** Pin [template]'s capture shortcut; false when the launcher can't pin shortcuts. */
    suspend fun pinShortcut(template: CaptureTemplate): Boolean
}

val LocalCaptureHost = staticCompositionLocalOf<CaptureHost> {
    error("CaptureHost not provided; wrap the Capture feature in CaptureHostProvider")
}
