package com.rrajath.grove.taskeditor.port

import android.content.Intent
import com.rrajath.grove.attachlib.attach.AttachConfig
import com.rrajath.grove.attachlib.attach.AttachmentFollow
import com.rrajath.grove.attachlib.attach.AttachmentIntents
import com.rrajath.grove.attachlib.attach.AttachmentLifecycle
import com.rrajath.grove.attachlib.attach.AttachmentCopyManager
import com.rrajath.grove.coreorg.attach.IndexedAttachOwner
import com.rrajath.grove.coreorg.clock.ClockFix
import com.rrajath.grove.coreorg.clock.ClockId
import com.rrajath.grove.coreorg.clock.ClockResult
import com.rrajath.grove.coreorg.clock.FileWrite
import com.rrajath.grove.coreorg.clock.RunningClock
import com.rrajath.grove.coreorg.org.OrgDocument
import com.rrajath.grove.coremodel.settings.SettingsSource
import com.rrajath.grove.coreorg.vault.FileStore
import androidx.compose.runtime.staticCompositionLocalOf
import com.rrajath.grove.coreorg.vault.Notebook
import com.rrajath.grove.orgeditorui.ui.editor.LinkSearchItem
import kotlinx.collections.immutable.ImmutableList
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

/** Settings the document view model reads and the one value (last refile target) it writes. */
interface TaskEditorSettings : SettingsSource {
    suspend fun setLastRefileTarget(fileName: String, headingPath: List<String>)
}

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

/** One indexed heading location, without exposing the Room row type. */
data class TaskNoteLocation(val fileName: String, val lineIndex: Int)

/**
 * Read-only index queries the task editor view models need. `:app` implements
 * this over Room; the module no longer sees `GroveDatabase` or a DAO, so the
 * view models can be tested with a small fake and a schema change cannot reach
 * into UI code.
 */
interface TaskEditorIndex {
    suspend fun allTagStrings(): List<String>

    suspend fun notebooks(): List<Notebook>

    suspend fun noteLocationByOrgId(id: String): TaskNoteLocation?

    suspend fun noteLocationByCustomId(customId: String): TaskNoteLocation?

    suspend fun notebookByOrgId(id: String): String?

    suspend fun propertyKeyCounts(): Map<String, Int>

    /** Notebooks and headings for the link picker, from one consistent snapshot. */
    suspend fun linkPickerSearchIndex(): ImmutableList<LinkSearchItem>

    /** Search rows for the refile/location picker. */
    suspend fun refileSearchIndex(): ImmutableList<LinkSearchItem>
}
