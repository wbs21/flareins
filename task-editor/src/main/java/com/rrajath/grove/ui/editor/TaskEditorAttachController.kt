package com.rrajath.grove.taskeditor.ui.editor

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import com.rrajath.grove.attachlib.attach.AttachConfig
import com.rrajath.grove.attachlib.attach.AttachFileContext
import com.rrajath.grove.attachlib.attach.AttachOwner
import com.rrajath.grove.coreorg.org.newOrgId
import com.rrajath.grove.coremodel.settings.AttachAutoTag
import com.rrajath.grove.taskeditor.port.LocalTaskEditorAttachEnvironment
import com.rrajath.grove.orgeditorui.ui.editor.AttachController
import com.rrajath.grove.orgeditorui.ui.editor.DiskHeadingMarks
import com.rrajath.grove.orgeditorui.ui.editor.rememberAttachController

/**
 * Editor attach controller wired from [LocalTaskEditorAttachEnvironment], which
 * `:app` provides from `GroveApplication`. Keeps this module free of the
 * application class while reusing the shared toolkit in `:org-editor-ui`.
 */
@Composable
fun rememberTaskEditorAttachController(
    textState: TextFieldState,
    orgFile: String,
    bufferReady: Boolean,
    addDiskFileId: (suspend (orgFile: String, id: String) -> Boolean)? = null,
    pendingFileId: String? = null,
    introOfFile: Boolean = false,
    onOwnerAttached: ((AttachOwner) -> Unit)? = null,
    fileContext: (suspend () -> AttachFileContext?)? = null,
    markDiskHeading: (suspend (orgFile: String, owner: AttachOwner.Heading, id: String?, tag: String) -> DiskHeadingMarks?)? = null,
): AttachController {
    val env = LocalTaskEditorAttachEnvironment.current
    return rememberAttachController(
        textState,
        orgFile,
        bufferReady,
        manager = env?.manager,
        indexedOwners = { env?.indexedOwners().orEmpty() },
        addDiskFileId = addDiskFileId,
        pendingFileId = pendingFileId,
        introOfFile = introOfFile,
        onOwnerAttached = onOwnerAttached,
        fileContext = fileContext,
        markDiskHeading = markDiskHeading,
        autoTag = { env?.autoTag() ?: AttachAutoTag.DEFAULT },
        orgIds = { env?.newOrgId() ?: newOrgId() },
        attachConfig = { env?.attachConfig() ?: AttachConfig.Default },
        storeProvider = { env?.store() },
    )
}
