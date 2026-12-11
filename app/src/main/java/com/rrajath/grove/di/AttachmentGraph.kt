package com.rrajath.grove.di

import android.widget.Toast
import androidx.core.net.toUri
import com.rrajath.grove.attachlib.R as AttachR
import com.rrajath.grove.attachlib.attach.AttachConfig
import com.rrajath.grove.attachlib.attach.AttachConfigSource
import com.rrajath.grove.attachlib.attach.AttachDirChange
import com.rrajath.grove.attachlib.attach.AttachDirChangeDetector
import com.rrajath.grove.attachlib.attach.AttachDirMoves
import com.rrajath.grove.attachlib.attach.AttachDisplaySettings
import com.rrajath.grove.attachlib.attach.AttachDone
import com.rrajath.grove.attachlib.attach.AttachMoveOutcome
import com.rrajath.grove.attachlib.attach.AttachOwner
import com.rrajath.grove.attachlib.attach.AttachmentCopyManager
import com.rrajath.grove.attachlib.attach.AttachmentFiles
import com.rrajath.grove.attachlib.attach.AttachmentFollow
import com.rrajath.grove.attachlib.attach.AttachmentIntents
import com.rrajath.grove.attachlib.attach.AttachmentLifecycle
import com.rrajath.grove.attachlib.attach.AttachmentLifecycleSource
import com.rrajath.grove.attachlib.attach.AttachmentStatusCache
import com.rrajath.grove.attachlib.attach.IdHolders
import com.rrajath.grove.attachlib.attach.ImageTranscoder
import com.rrajath.grove.attachlib.attach.PreviewChipChecker
import com.rrajath.grove.attachlib.attach.SettingsAttachConfigSource
import com.rrajath.grove.attachlib.attach.applyAttachDoneToFile
import com.rrajath.grove.attachlib.attach.onConfigChange
import com.rrajath.grove.coreorg.org.OrgDocument
import com.rrajath.grove.coreorg.vault.FileStore
import com.rrajath.grove.coremodel.ui.util.UiText
import com.rrajath.grove.coreui.ui.util.resolve
import java.io.File
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Attachment services: copy-in, lookup/config, status cache, lifecycle moves
 * and the follow/refile hooks. All of them are thin adapters over `:attach`'s
 * pure rules; the Android bits (content resolver, toasts, image transcoding)
 * stay here in `:app`.
 */
internal class AttachmentGraph(private val root: AppGraph) {

    private val app get() = root.app

    /**
     * Runs attach copies on the main thread with I/O on
     * [com.rrajath.grove.coremodel.AppDispatchers.io], so a copy finishes even
     * after its editor closed; then the links go into the file on disk instead
     * of the editor buffer.
     */
    val attachmentCopyManager: AttachmentCopyManager by lazy {
        AttachmentCopyManager(
            scope = CoroutineScope(root.appScope.coroutineContext + root.dispatchers.main),
            io = root.dispatchers.io,
            store = { root.fileStore.value },
            opener = { uri -> app.contentResolver.openInputStream(uri.toUri()) },
            fallback = { done -> applyAttachToFile(done) },
            notify = { message ->
                Toast.makeText(app, message.resolve(app), Toast.LENGTH_SHORT).show()
            },
            photoProcessor = ImageTranscoder(File(app.cacheDir, "attach-transcode")),
            photoLongEdge = { root.settingsRepository.settings.first().attachPhotoSize.longEdge },
            onFilesAdded = { if (attachmentStatusCacheLazy.isInitialized()) attachmentStatusCache.invalidateMissing() },
        )
    }

    /**
     * The org-attach config (Settings § Attachments' attachment folder) every
     * attachment resolver, lookup and lifecycle uses.
     */
    val attachConfigSource: AttachConfigSource by lazy {
        SettingsAttachConfigSource(
            root.settingsRepository.settings.map { it.attachFolder },
            root.appScope,
        )
    }

    /**
     * Read-mode attachment existence and image-size cache. Each finished sync drops its Missing entries, so a file that
     * Syncthing delivers later appears without reopening the note. Everything
     * is dropped when the app comes back to the foreground (files may have
     * changed outside it), after attachment moves and deletes, and Missing
     * entries after an attach copies files in.
     */
    private val attachmentStatusCacheLazy = lazy {
        AttachmentStatusCache().also { cache ->
            root.appScope.launch {
                root.syncManager.lastResult.drop(1).collect {
                    root.fileStore.value?.dropRawSnapshots()
                    cache.invalidateMissing()
                }
            }
            // Every cached answer was resolved under the old config.
            attachConfigSource.onConfigChange(root.appScope) { cache.clear() }
        }
    }
    val attachmentStatusCache: AttachmentStatusCache by attachmentStatusCacheLazy

    /** Whether the cache has been touched yet; lets lifecycle code skip warming it. */
    val attachmentStatusCacheInitialized: Boolean get() = attachmentStatusCacheLazy.isInitialized()

    /** Attach display settings read by the attach module's rendering layer. */
    val attachmentDisplay: StateFlow<AttachDisplaySettings?> by lazy {
        root.settingsRepository.settings
            .map {
                AttachDisplaySettings(it.attachImageWidth, it.attachImageWidthPx)
            }
            .stateIn(root.appScope, SharingStarted.Eagerly, null)
    }

    /** I/O dispatcher for the attach module's rendering/lookup work. */
    val attachmentIo: CoroutineDispatcher get() = root.dispatchers.io

    /** Existence checks for outline and search attachment chips; shares [attachmentStatusCache]. */
    val previewChipChecker: PreviewChipChecker by lazy {
        PreviewChipChecker(
            store = { root.fileStore.value },
            config = { attachConfigSource.current() },
            cache = attachmentStatusCache,
            loadDoc = { file -> root.vault.value?.open(file) },
            io = root.dispatchers.io,
        )
    }

    /**
     * Keeps attach dirs with their notes on notebook/folder moves and deletes,
     * heading deletes, and refiles (null before a vault is picked). One instance per store, so its
     * operations stay serialized. Read synchronously from [root.fileStore]'s current
     * value; see [AttachmentLifecycleSource] for why it is not a StateFlow.
     */
    fun attachmentLifecycle(): AttachmentLifecycle? = attachmentLifecycles.current()

    fun attachConfig(): AttachConfig = attachConfigSource.current()

    fun string(id: Int, vararg args: Any): String = app.getString(id, *args)

    suspend fun openAttachment(store: FileStore, path: String): AttachmentIntents.Result =
        AttachmentIntents.open(app, store, path)

    private val attachmentLifecycles = AttachmentLifecycleSource(
        enabled = true,
        store = { root.fileStore.value },
        config = { attachConfigSource.current() },
        create = { store, config ->
            AttachmentLifecycle(
                store, roomIdHolders, config,
                onChanged = { if (attachmentStatusCacheLazy.isInitialized()) attachmentStatusCache.clear() },
            )
        },
    )

    private val roomIdHolders = IdHolders { ids ->
        ids.distinct().chunked(400)
            .flatMap { root.database.indexDao().filesHoldingOrgIds(it) }
            .groupBy({ it.orgId }, { it.fileName })
            .mapValues { it.value.toSet() }
    }

    /** Moves attach dirs after refiles and archives across directories; see [attachmentLifecycle]. */
    val attachmentFollow: AttachmentFollow =
        AttachmentFollow { writes, action ->
            root.appScope.launch {
                val lifecycle = attachmentLifecycle() ?: return@launch
                // The lifecycle's onChanged drops the status cache.
                val result = runCatching { lifecycle.followMovedOwners(writes) }.getOrNull() ?: return@launch
                if (result.failed > 0) {
                    val text = app.resources.getQuantityString(action.failedRes, result.failed, result.failed)
                    withContext(root.dispatchers.main) {
                        Toast.makeText(app, text, Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }

    /** Moves attach dirs after an editor save changed a `:DIR:`; see [AttachDirChange]. */
    val attachDirMoves: AttachDirMoves = object : AttachDirMoves {
        override suspend fun detect(
            orgFile: String,
            baseline: List<AttachOwner>,
            after: OrgDocument,
        ): List<AttachDirChange> {
            val store = root.fileStore.value ?: return emptyList()
            return withContext(root.dispatchers.io) {
                runCatching {
                    AttachDirChangeDetector(
                        AttachmentFiles(store),
                        attachConfigSource.current(),
                        indexedOwners = { root.database.indexDao().attachOwners() },
                    ).detect(orgFile, baseline, after)
                }.getOrDefault(emptyList())
            }
        }

        override suspend fun apply(changes: List<AttachDirChange>): AttachMoveOutcome {
            if (changes.none { it is AttachDirChange.Move }) {
                return AttachMoveOutcome()
            }
            // The app scope owns the work, so leaving the editor can't cancel a half-done move.
            val job = root.appScope.async(root.dispatchers.io) {
                val lifecycle = attachmentLifecycle() ?: return@async AttachMoveOutcome(failed = changes.size)
                // The lifecycle's onChanged drops the status cache.
                runCatching { lifecycle.applyDirChanges(changes) }
                    .getOrElse { AttachMoveOutcome(failed = changes.size) }
            }
            val outcome = job.await()
            if (outcome.failed > 0) {
                val text = app.resources.getQuantityString(AttachR.plurals.attach_move_failed, outcome.failed, outcome.failed)
                withContext(root.dispatchers.main) {
                    Toast.makeText(app, text, Toast.LENGTH_SHORT).show()
                }
            }
            return outcome
        }
    }

    private suspend fun applyAttachToFile(done: AttachDone): UiText? =
        applyAttachDoneToFile(root.vault.value, done) { file, text ->
            root.syncManager.requestReindex(file, text, "attach")
        }
}
