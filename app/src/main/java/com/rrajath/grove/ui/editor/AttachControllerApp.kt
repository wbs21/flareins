package com.rrajath.grove.ui.editor

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import com.rrajath.grove.GroveApplication
import com.rrajath.grove.attach.AttachConfig
import com.rrajath.grove.attach.AttachFileContext
import com.rrajath.grove.attach.AttachOwner
import com.rrajath.grove.org.newOrgId
import com.rrajath.grove.settings.AttachAutoTag
import kotlinx.coroutines.flow.first

/**
 * Sets up attach for one editor field against the app's vault, settings and
 * database. Lives in `:app` because it reads [GroveApplication]; the shared
 * toolkit in `:org-editor-ui` exposes the app-free overload this delegates to.
 *
 * [bufferReady] is false until the editor has loaded its buffer; picker results
 * delivered before that (a recreated activity after a process death) wait for it.
 */
@Composable
fun rememberAttachController(
    textState: TextFieldState,
    orgFile: String,
    bufferReady: Boolean,
    /** Quick capture only: see [AttachController]'s `addDiskFileId`. */
    addDiskFileId: (suspend (orgFile: String, id: String) -> Boolean)? = null,
    /** Quick capture only: see [AttachController]'s `pendingFileId`. */
    pendingFileId: String? = null,
    /** Intro editor only: see [AttachController]'s `introOfFile`. */
    introOfFile: Boolean = false,
    /** See [AttachController]'s `onOwnerAttached`. */
    onOwnerAttached: ((AttachOwner) -> Unit)? = null,
    /** Single-heading editor and quick capture: see [AttachController]'s `fileContext`. */
    fileContext: (suspend () -> AttachFileContext?)? = null,
    /** Quick capture only: see [AttachController]'s `markDiskHeading`. */
    markDiskHeading: (suspend (orgFile: String, owner: AttachOwner.Heading, id: String?, tag: String) -> DiskHeadingMarks?)? = null,
): AttachController {
    val app = LocalContext.current.applicationContext as? GroveApplication
    return rememberAttachController(
        textState, orgFile, bufferReady,
        manager = app?.attachmentCopyManager,
        indexedOwners = { app?.database?.indexDao()?.attachOwners().orEmpty() },
        storeProvider = { app?.fileStore?.value },
        // No app (previews): the store is null too, so nothing resolves.
        attachConfig = { app?.attachConfigSource?.current() ?: AttachConfig.Default },
        autoTag = { app?.settingsRepository?.settings?.first()?.attachAutoTag ?: AttachAutoTag.DEFAULT },
        addDiskFileId = addDiskFileId,
        pendingFileId = pendingFileId,
        introOfFile = introOfFile,
        onOwnerAttached = onOwnerAttached,
        fileContext = fileContext,
        markDiskHeading = markDiskHeading,
        orgIds = { app?.orgIdAllocator?.next() ?: newOrgId() },
    )
}
