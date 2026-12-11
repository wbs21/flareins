package com.rrajath.grove.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.rrajath.grove.GroveApplication
import com.rrajath.grove.attachlib.attach.AttachConfig
import com.rrajath.grove.attachlib.attach.AttachmentCopyManager
import com.rrajath.grove.coreorg.attach.IndexedAttachOwner
import com.rrajath.grove.taskeditor.port.LocalTaskEditorAttachEnvironment
import com.rrajath.grove.taskeditor.port.TaskEditorAttachEnvironment
import com.rrajath.grove.coreorg.vault.FileStore
import kotlinx.coroutines.flow.first

/**
 * Supplies the `:task-editor` attach controller with the app-owned attachment
 * environment (copy manager, index, store, config) without the module ever
 * touching [GroveApplication].
 */
@Composable
fun TaskEditorAttachEnvironmentProvider(content: @Composable () -> Unit) {
    val app = LocalContext.current.applicationContext as? GroveApplication
    val env = remember(app) { app?.let(::AppTaskEditorAttachEnvironment) }
    CompositionLocalProvider(LocalTaskEditorAttachEnvironment provides env, content = content)
}

internal class AppTaskEditorAttachEnvironment(private val app: GroveApplication) : TaskEditorAttachEnvironment {
    override val manager: AttachmentCopyManager get() = app.attachmentCopyManager

    override suspend fun indexedOwners(): List<IndexedAttachOwner> =
        app.database.indexDao().attachOwners()

    override fun store(): FileStore? = app.fileStore.value

    override fun attachConfig(): AttachConfig = app.attachConfigSource.current()

    override suspend fun autoTag(): String = app.settingsRepository.settings.first().attachAutoTag

    override suspend fun newOrgId(): String = app.orgIdAllocator.next()
}
