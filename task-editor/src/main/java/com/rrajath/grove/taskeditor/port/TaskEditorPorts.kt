package com.rrajath.grove.taskeditor.port

import android.content.Intent
import com.rrajath.grove.attachlib.attach.AttachConfig
import com.rrajath.grove.attachlib.attach.AttachmentFollow
import com.rrajath.grove.attachlib.attach.AttachmentIntents
import com.rrajath.grove.attachlib.attach.AttachmentLifecycle
import com.rrajath.grove.attachlib.attach.AttachmentCopyManager
import com.rrajath.grove.coredata.data.IndexedAttachOwner
import com.rrajath.grove.coremodel.clock.ClockFix
import com.rrajath.grove.coremodel.clock.ClockId
import com.rrajath.grove.coremodel.clock.ClockResult
import com.rrajath.grove.coremodel.clock.FileWrite
import com.rrajath.grove.coremodel.clock.RunningClock
import com.rrajath.grove.coredata.data.FavoriteNote
import com.rrajath.grove.coreorg.org.OrgDocument
import com.rrajath.grove.coremodel.settings.SettingsSource
import com.rrajath.grove.coreorg.vault.FileStore
import androidx.compose.runtime.staticCompositionLocalOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow

/**
 * The clock operations the editor view models use. `:app`'s `ClockService`
 * implements it directly; the module only sees this narrow surface.
 */
interface TaskEditorClock {
    /** Every file set a clock action saved, as it lands (see `ClockService.writes`). */
    val writes: Flow<List<FileWrite>>

    suspend fun clockIn(
        fileName: String,
        lineIndex: Int,
        base: OrgDocument? = null,
        fixes: Map<ClockId, ClockFix> = emptyMap(),
        switchConfirmed: Boolean = false,
    ): ClockResult

    suspend fun clockOut(clock: RunningClock, base: OrgDocument? = null): ClockResult

    suspend fun cancel(clock: RunningClock, base: OrgDocument? = null): ClockResult

    suspend fun clockInBuffer(
        fileName: String?,
        buffer: OrgDocument,
        lineIndex: Int,
        fixes: Map<ClockId, ClockFix> = emptyMap(),
        switchConfirmed: Boolean = false,
    ): ClockResult

    suspend fun clockOutBuffer(buffer: OrgDocument, lineIndex: Int): String?

    fun cancelBuffer(buffer: OrgDocument, lineIndex: Int): String?
}

/** The favorites operations the document view model uses. */
interface FavoritesSource {
    val favorites: Flow<List<FavoriteNote>>
    suspend fun addFavorite(note: FavoriteNote)
    suspend fun removeFavorite(fileName: String, lineIndex: Int, customId: String? = null)
}

/** Settings the document view model reads and the one value (last refile target) it writes. */
interface TaskEditorSettings : SettingsSource {
    suspend fun setLastRefileTarget(fileName: String, headingPath: List<String>)
}

/** Capture templates, narrowed to what the editor needs (it currently only receives them). */
interface TemplateProvider {
    val templates: Flow<List<TaskTemplate>>
}

/** Minimal template shape exposed to the editor. */
data class TaskTemplate(
    val id: String,
    val name: String,
    val targetFile: String,
)

/**
 * App-owned services `DocumentViewModel` used to read straight off
 * `GroveApplication`: the process scope, activity launching, attachment
 * config/lifecycle, resource strings and the "open with" chooser.
 */
interface TaskEditorAppPort {
    val appScope: CoroutineScope
    val attachmentFollow: AttachmentFollow

    fun startActivity(intent: Intent)
    fun attachConfig(): AttachConfig
    fun attachmentLifecycle(): AttachmentLifecycle?
    fun string(id: Int, vararg args: Any): String
    suspend fun openAttachment(store: FileStore, path: String): AttachmentIntents.Result
}

/**
 * Environment the editor's attach controller needs, supplied by `:app` through
 * [LocalTaskEditorAttachEnvironment] so the module never reads
 * `GroveApplication`.
 */
interface TaskEditorAttachEnvironment {
    val manager: AttachmentCopyManager?
    suspend fun indexedOwners(): List<IndexedAttachOwner>
    fun store(): FileStore?
    fun attachConfig(): AttachConfig
    suspend fun autoTag(): String
    suspend fun newOrgId(): String
}

val LocalTaskEditorAttachEnvironment = staticCompositionLocalOf<TaskEditorAttachEnvironment?> { null }
