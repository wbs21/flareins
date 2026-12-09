package com.rrajath.grove.attachui.ui.attach

import androidx.compose.runtime.staticCompositionLocalOf
import com.rrajath.grove.attachlib.attach.AttachConfig
import com.rrajath.grove.attachlib.attach.AttachConfigSource
import com.rrajath.grove.attachlib.attach.AttachDisplaySettings
import com.rrajath.grove.attachlib.attach.AttachmentHost
import com.rrajath.grove.attachlib.attach.AttachmentStatusCache
import com.rrajath.grove.attachlib.attach.PreviewChipChecker
import com.rrajath.grove.coreorg.vault.FileStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * The app-owned [AttachmentHost] for the current composition. `:app` provides
 * its `GroveApplication` at every root that can render attachments.
 *
 * The default is a no-op host, the same behavior as the old
 * `applicationContext as? AttachmentHost` returning null in previews and other
 * host-less compositions: no store, no cache entries and no chip checks.
 */
val LocalAttachmentHost = staticCompositionLocalOf<AttachmentHost> { NoOpAttachmentHost }

internal object NoOpAttachmentHost : AttachmentHost {
    override val fileStore: StateFlow<FileStore?> = MutableStateFlow(null)

    override val attachConfigSource: AttachConfigSource = object : AttachConfigSource {
        override val config: StateFlow<AttachConfig?> = MutableStateFlow(null)
    }

    override val attachmentStatusCache = AttachmentStatusCache()

    override val previewChipChecker = PreviewChipChecker(
        store = { null },
        config = { attachConfigSource.current() },
        cache = attachmentStatusCache,
        loadDoc = { null },
        io = Dispatchers.Unconfined,
    )

    override val attachmentDisplay: StateFlow<AttachDisplaySettings?> = MutableStateFlow(null)

    override val attachmentIo = Dispatchers.Unconfined
}
