package com.rrajath.grove.attachlib.attach

import com.rrajath.grove.coremodel.settings.AttachImageWidth
import com.rrajath.grove.coreorg.vault.FileStore
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.StateFlow

/** The attach-related settings the rendering layer reads (Settings § Attachments). */
data class AttachDisplaySettings(
    /** Read-mode inline image width mode. */
    val imageWidth: AttachImageWidth,
    /** Read-mode inline image width in px when [imageWidth] is FIXED. */
    val imageWidthPx: Int,
)

/**
 * The app-owned attachment services the UI layer needs. `GroveApplication`
 * implements this, so a screen can reach the vault, config and caches through
 * the application context without this module depending on `:app`.
 */
interface AttachmentHost {
    /** The open vault's store, or null before a vault is picked. */
    val fileStore: StateFlow<FileStore?>

    /** The org-attach config (Settings § Attachments' attachment folder). */
    val attachConfigSource: AttachConfigSource

    /** Read-mode attachment existence and image-size cache. */
    val attachmentStatusCache: AttachmentStatusCache

    /** Existence checks for outline and search attachment chips. */
    val previewChipChecker: PreviewChipChecker

    /** Attach display settings, or null while settings are still loading. */
    val attachmentDisplay: StateFlow<AttachDisplaySettings?>

    /** I/O dispatcher owned by the app. */
    val attachmentIo: CoroutineDispatcher
}

