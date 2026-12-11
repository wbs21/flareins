package com.flareins.app.data

import android.content.Context
import com.flareins.app.lan.ConflictChoice
import com.flareins.app.lan.FileMeta
import com.flareins.app.lan.FileState
import com.flareins.app.lan.LanSyncState
import com.flareins.app.lan.SyncConflictRecord
import com.flareins.app.lan.resolutionMeta
import com.flareins.engine.Engine
import com.flareins.engine.Symlinks
import com.flareins.engine.VaultWriteLock
import com.flareins.engine.VaultPathPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

enum class RecoverySetKind { SYNC_SNAPSHOT, SYNC_TRASH, PAGE_RECOVERY }

data class RecoverySet(
    val id: String,
    val kind: RecoverySetKind,
    val directory: File,
    val createdAt: Long,
    val fileCount: Int,
    val size: Long,
    val targetPath: String? = null,
    val sourceFile: File? = null,
)

data class RecoveryRestoreResult(
    val restored: Int,
    val skipped: Int,
    val failedPaths: List<String> = emptyList(),
)

data class RecoveryPreview(
    val filePaths: List<String>,
    val textPreview: String? = null,
)

/** Unified access to backups, sync safety snapshots, sync trash and page recovery points. */
class RecoveryManager(
    context: Context,
    private val engineProvider: () -> Engine,
    private val filesDir: File = context.applicationContext.filesDir,
    private val onConflictsChanged: () -> Unit = {},
    private val onConflictResolved: suspend (FileMeta) -> Unit = {},
    /**
     * Fetches a remote version that was not captured when the conflict was
     * recorded (legacy conflicts). Called before the vault gate is taken.
     */
    private val onConflictRemoteContent: suspend (SyncConflictRecord) -> ByteArray? = { null },
    private val nodeId: () -> String = { "android" },
    private val vaultGate: VaultWriteLock? = null,
) {
    private val appContext = context.applicationContext
    private val engine: Engine get() = engineProvider()

    suspend fun list(): List<RecoverySet> = withContext(Dispatchers.IO) {
        val root = SyncStateDirs.root(engine, filesDir)
        val result = mutableListOf<RecoverySet>()
        listDirectories(File(root, "sync-snapshots"), RecoverySetKind.SYNC_SNAPSHOT, result)
        listDirectories(File(root, "sync-trash"), RecoverySetKind.SYNC_TRASH, result)
        engine.recoveryDirectory.listFiles().orEmpty()
            .filter { it.isDirectory }
            .forEach { directory ->
                val target = runCatching {
                    File(directory, "path.txt").readText(Charsets.UTF_8).trim()
                }.getOrNull()?.takeIf { it.isNotEmpty() } ?: return@forEach
                val source = directory.listFiles().orEmpty()
                    .filter { it.isFile && it.extension == "md" }
                    .maxByOrNull { it.name } ?: return@forEach
                result += RecoverySet(
                    id = "recovery-${directory.name}-${source.name}",
                    kind = RecoverySetKind.PAGE_RECOVERY,
                    directory = directory,
                    createdAt = source.lastModified(),
                    fileCount = 1,
                    size = source.length(),
                    targetPath = target,
                    sourceFile = source,
                )
            }
        result.sortedByDescending { it.createdAt }
    }

    suspend fun restore(set: RecoverySet): RecoveryRestoreResult = vaultWrite {
        restoreUnlocked(set)
    }

    private suspend fun restoreUnlocked(set: RecoverySet): RecoveryRestoreResult = withContext(Dispatchers.IO) {
        createSafetySnapshot()
        when (set.kind) {
            RecoverySetKind.PAGE_RECOVERY -> {
                val target = set.targetPath ?: throw IllegalStateException("recovery target missing")
                val source = set.sourceFile ?: throw IllegalStateException("recovery source missing")
                val content = source.readText(Charsets.UTF_8)
                if (engine.vault.exists(target)) {
                    engine.updateNote(target, content)
                } else {
                    engine.createNote(target, content)
                }
                RecoveryRestoreResult(restored = 1, skipped = 0)
            }
            RecoverySetKind.SYNC_SNAPSHOT,
            RecoverySetKind.SYNC_TRASH,
            -> {
                var restored = 0
                var skipped = 0
                val failedPaths = mutableListOf<String>()
                set.directory.walkTopDown()
                    .filter { it.isFile }
                    .forEach { source ->
                        val relative = source.toRelativeString(set.directory)
                            .replace(File.separatorChar, '/')
                        if (Symlinks.isSymbolicLink(set.directory, source)) {
                            skipped++
                            failedPaths += relative
                            return@forEach
                        }
                        try {
                            source.inputStream().use { input ->
                                engine.vault.writeBytes(input, relative)
                            }
                            restored++
                        } catch (error: CancellationException) {
                            throw error
                        } catch (_: Exception) {
                            skipped++
                            failedPaths += relative
                        }
                    }
                engine.reconcile()
                RecoveryRestoreResult(
                    restored = restored,
                    skipped = skipped,
                    failedPaths = failedPaths.take(20),
                )
            }
        }
    }

    suspend fun preview(set: RecoverySet): RecoveryPreview = vaultWrite {
        withContext(Dispatchers.IO) {
        val files = when (set.kind) {
            RecoverySetKind.PAGE_RECOVERY -> listOfNotNull(set.sourceFile)
            RecoverySetKind.SYNC_SNAPSHOT,
            RecoverySetKind.SYNC_TRASH,
            -> set.directory.walkTopDown().filter { it.isFile }.take(50).toList()
        }
        val previewFile = files.firstOrNull { it.extension == "md" }
            ?: set.sourceFile
            ?: files.firstOrNull()
        RecoveryPreview(
            filePaths = if (set.kind == RecoverySetKind.PAGE_RECOVERY) {
                listOfNotNull(set.targetPath ?: set.sourceFile?.name)
            } else {
                files.map { it.toRelativeString(set.directory).replace(File.separatorChar, '/') }
            },
            textPreview = previewFile?.let { source ->
                runCatching { source.readText(Charsets.UTF_8).take(800) }.getOrNull()
            },
        )
        }
    }

    fun conflicts(): List<SyncConflictRecord> =
        LanSyncState(appContext).loadConflicts().sortedByDescending { it.createdAt }

    suspend fun restoreConflicts(conflicts: List<SyncConflictRecord>): RecoveryRestoreResult =
        vaultWrite { restoreConflictsUnlocked(conflicts) }

    private suspend fun restoreConflictsUnlocked(
        conflicts: List<SyncConflictRecord>,
    ): RecoveryRestoreResult = withContext(Dispatchers.IO) {
            createSafetySnapshot()
            var restored = 0
            val failedPaths = mutableListOf<String>()
            val restoredConflicts = mutableListOf<SyncConflictRecord>()
            val syncState = LanSyncState(appContext)
            val metaStore = SyncMetaStore(appContext)
            val syncBase = syncState.loadBase()
            conflicts.forEach { conflict ->
                val sourcePath = conflict.conflictPath ?: run {
                    failedPaths += conflict.path
                    return@forEach
                }
                try {
                    val copy = ConflictCopyStore.read(engine, sourcePath)
                    if (copy != null) {
                        engine.vault.writeBytes(copy.content.inputStream(), conflict.path)
                    } else {
                        // Legacy Markdown copies are still readable during migration.
                        val bytes = engine.vault.readBytes(sourcePath)
                        engine.vault.writeBytes(java.io.ByteArrayInputStream(bytes), conflict.path)
                    }
                    restored++
                    restoredConflicts += conflict
                    if (conflict.remoteHash == null) {
                        syncBase.remove(conflict.path)
                    } else {
                        syncBase[conflict.path] = conflict.remoteHash
                    }
                    // The content now lives at conflict.path again; leaving the
                    // JSON copies behind would only accumulate vault clutter.
                    listOfNotNull(conflict.conflictPath, conflict.remoteConflictPath).forEach { copy ->
                        runCatching {
                            if (engine.vault.exists(copy)) engine.vault.remove(copy)
                        }
                        metaStore.remove(copy)
                    }
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    failedPaths += conflict.path
                }
            }
            engine.reconcile()
            if (restoredConflicts.isNotEmpty()) {
                syncState.saveBase(syncBase)
                syncState.removeConflicts(restoredConflicts)
                onConflictsChanged()
            }
            RecoveryRestoreResult(restored, failedPaths.size, failedPaths.take(20))
        }

    data class ConflictSides(
        val local: String?,
        val remote: String?,
        val localDeleted: Boolean,
        val remoteDeleted: Boolean,
        val localModifiedAt: Long?,
        val remoteModifiedAt: Long?,
    )

    /**
     * The two versions a pending conflict would resolve to, for preview. Uses
     * the live file when it still matches one side and the stored copy otherwise.
     */
    suspend fun conflictSides(record: SyncConflictRecord): ConflictSides =
        withContext(Dispatchers.IO) {
            val live = if (engine.vault.exists(record.path)) {
                runCatching { engine.vault.read(record.path) }.getOrNull()
            } else {
                null
            }
            val liveHash = live?.let { sha256(it.toByteArray()) }
            val liveModifiedAt = runCatching {
                engine.vault.signature(record.path)?.mtimeMs
            }.getOrNull()
            val localCopy = record.conflictPath?.let { ConflictCopyStore.read(engine, it) }
            val remoteCopy = record.remoteConflictPath?.let { ConflictCopyStore.read(engine, it) }
            val localLive = live != null && liveHash == record.localHash
            val remoteLive = live != null && liveHash == record.remoteHash
            val local = when {
                record.localState == FileState.DELETED -> null
                localLive -> live
                else -> localCopy?.text
            }
            val remote = when {
                record.remoteState == FileState.DELETED -> null
                remoteLive -> live
                else -> remoteCopy?.text
            }
            ConflictSides(
                local = local,
                remote = remote,
                localDeleted = record.localState == FileState.DELETED,
                remoteDeleted = record.remoteState == FileState.DELETED,
                localModifiedAt = when {
                    record.localState == FileState.DELETED -> null
                    record.localMtime != null -> record.localMtime
                    localLive -> liveModifiedAt
                    else -> localCopy?.createdAt
                },
                remoteModifiedAt = when {
                    record.remoteState == FileState.DELETED -> null
                    record.remoteMtime != null -> record.remoteMtime
                    remoteLive -> liveModifiedAt
                    else -> remoteCopy?.createdAt
                },
            )
        }

    /**
     * Resolves a conflict with an explicit user choice. Legacy records without
     * version vectors fall back to copying the recovery copy over the live file.
     */
    suspend fun resolveConflict(
        record: SyncConflictRecord,
        choice: ConflictChoice,
    ): RecoveryRestoreResult {
        // Fetch outside the vault gate: the LAN service may already hold its
        // operation lock while waiting for that gate during a sync.
        val liveHash = currentHash(record.path)
        val needsRemote = choice != ConflictChoice.KEEP_LOCAL &&
            record.remoteState != FileState.DELETED &&
            liveHash != record.remoteHash
        val remoteBytes = if (needsRemote) remoteVersionBytes(record) else null
        val outcome = vaultWrite {
            resolveConflictUnlocked(record, choice, remoteBytes)
        }
        if (outcome.result.failedPaths.isEmpty() && outcome.winningMeta != null) {
            onConflictResolved(outcome.winningMeta)
            outcome.extraMeta?.let { onConflictResolved(it) }
            finishConflict(record, choice)
        }
        return outcome.result
    }

    /** Resolves a batch of conflicts sequentially, keeping one safety snapshot per conflict. */
    suspend fun resolveConflicts(
        records: List<SyncConflictRecord>,
        choice: ConflictChoice,
    ): RecoveryRestoreResult = withContext(Dispatchers.IO) {
        var restored = 0
        val failed = mutableListOf<String>()
        records.forEach { record ->
            val result = resolveConflict(record, choice)
            if (result.failedPaths.isEmpty()) {
                restored++
            } else {
                failed.addAll(result.failedPaths)
            }
        }
        RecoveryRestoreResult(restored, failed.size, failed.take(20))
    }

    /**
     * Forgets a conflict after resolution. Every choice now materializes the
     * chosen version, so both hidden JSON copies can be removed.
     */
    suspend fun finishConflict(
        record: SyncConflictRecord,
        choice: ConflictChoice,
    ) = withContext(Dispatchers.IO) {
        val metaStore = SyncMetaStore(appContext)
        listOfNotNull(record.conflictPath, record.remoteConflictPath).forEach { path ->
            runCatching {
                if (engine.vault.exists(path)) engine.vault.remove(path)
            }
            metaStore.remove(path)
        }
        LanSyncState(appContext).removeConflicts(listOf(record))
        onConflictsChanged()
    }

    private suspend fun remoteVersionBytes(record: SyncConflictRecord): ByteArray? {
        val stored = record.remoteConflictPath
            ?.let { ConflictCopyStore.read(engine, it)?.content }
        if (stored != null) return stored
        return onConflictRemoteContent(record)
    }

    private fun currentHash(path: String): String? = runCatching {
        if (engine.vault.exists(path)) sha256(engine.vault.readBytes(path)) else null
    }.getOrNull()

    private fun writeContent(path: String, bytes: ByteArray) {
        if (VaultPathPolicy.isMarkdown(path)) {
            val text = String(bytes, Charsets.UTF_8)
            if (engine.vault.exists(path)) engine.updateNote(path, text) else engine.createNote(path, text)
        } else {
            engine.vault.writeBytes(bytes.inputStream(), path)
        }
    }

    private fun removeLive(path: String) {
        if (!engine.vault.exists(path)) return
        if (VaultPathPolicy.isMarkdown(path)) engine.purgeNote(path) else engine.vault.remove(path)
    }

    /** Visible sibling note, e.g. `foo (conflict 2026-12-06 2030).md`. */
    private fun visibleConflictPath(path: String, at: Long): String {
        val slash = path.lastIndexOf('/')
        val directory = if (slash >= 0) path.substring(0, slash + 1) else ""
        val name = path.substringAfterLast('/')
        val dot = name.lastIndexOf('.')
        val stem = if (dot > 0) name.substring(0, dot) else name
        val extension = if (dot > 0) name.substring(dot) else ""
        val stamp = SimpleDateFormat("yyyy-MM-dd HHmm", Locale.US).format(Date(at))
        var candidate = "$directory$stem (conflict $stamp)$extension"
        var suffix = 2
        while (engine.vault.exists(candidate)) {
            candidate = "$directory$stem (conflict $stamp $suffix)$extension"
            suffix++
        }
        return candidate
    }

    private suspend fun resolveConflictUnlocked(
        record: SyncConflictRecord,
        choice: ConflictChoice,
        remoteBytes: ByteArray?,
    ): ConflictOutcome = withContext(Dispatchers.IO) {
        val syncState = LanSyncState(appContext)
        val metaStore = SyncMetaStore(appContext)
        val node = nodeId().takeIf { it.isNotEmpty() } ?: "android"
        val now = System.currentTimeMillis()
        createSafetySnapshot()

        // Legacy conflicts have no vector clock. A fresh clock still dominates
        // both sides, so resolving one cannot be undone by a later manifest.
        val fresh = metaStore.nextClock(node)
        val localVc = record.localVc ?: fresh
        val remoteVc = record.remoteVc ?: fresh

        val local = FileMeta(
            path = record.path,
            state = record.localState ?: FileState.LIVE,
            vc = localVc,
            hash = record.localHash.orEmpty(),
            size = 0L,
            updatedBy = node,
            updatedAt = record.createdAt,
        )
        val remote = FileMeta(
            path = record.path,
            state = record.remoteState ?: FileState.LIVE,
            vc = remoteVc,
            hash = record.remoteHash.orEmpty(),
            size = 0L,
            updatedBy = "peer",
            updatedAt = record.createdAt,
        )
        val liveHash = currentHash(record.path)
        val liveBytes = if (liveHash != null) engine.vault.readBytes(record.path) else null
        fun localBytes(): ByteArray? =
            if (liveHash != null && liveHash == record.localHash) {
                liveBytes
            } else {
                record.conflictPath?.let { ConflictCopyStore.read(engine, it)?.content }
            }
        fun remoteBytesNow(): ByteArray? =
            if (liveHash != null && liveHash == record.remoteHash) {
                liveBytes
            } else {
                remoteBytes ?: record.remoteConflictPath
                    ?.let { ConflictCopyStore.read(engine, it)?.content }
            }

        var extraMeta: FileMeta? = null
        try {
            when (choice) {
                ConflictChoice.KEEP_LOCAL -> {
                    if (local.isTombstone) {
                        removeLive(record.path)
                    } else if (liveHash != record.localHash) {
                        // A pull-overwrite conflict leaves the remote bytes live; put
                        // the saved local version back.
                        val bytes = localBytes()
                            ?: throw IllegalStateException("local version unavailable")
                        writeContent(record.path, bytes)
                    }
                }
                ConflictChoice.KEEP_REMOTE -> {
                    if (remote.isTombstone) {
                        removeLive(record.path)
                    } else if (liveHash != record.remoteHash) {
                        val bytes = remoteBytesNow()
                            ?: throw IllegalStateException("remote version unavailable")
                        writeContent(record.path, bytes)
                    }
                }
                ConflictChoice.KEEP_BOTH -> {
                    if (local.isTombstone) {
                        // The local side was deleted; keep the surviving version.
                        if (!remote.isTombstone && liveHash != record.remoteHash) {
                            val bytes = remoteBytesNow()
                                ?: throw IllegalStateException("remote version unavailable")
                            writeContent(record.path, bytes)
                        }
                    } else if (!remote.isTombstone) {
                        val other = if (liveHash != null && liveHash == record.remoteHash) {
                            localBytes()
                        } else {
                            remoteBytesNow()
                        }
                        if (other == null) {
                            if (liveHash != record.localHash) {
                                throw IllegalStateException("other version unavailable")
                            }
                        } else {
                            val visible = visibleConflictPath(record.path, record.createdAt)
                            writeContent(visible, other)
                            val copyMeta = FileMeta(
                                path = visible,
                                state = FileState.LIVE,
                                vc = metaStore.nextClock(node),
                                hash = sha256(other),
                                size = other.size.toLong(),
                                updatedBy = node,
                                updatedAt = now,
                            )
                            metaStore.set(copyMeta)
                            extraMeta = copyMeta
                        }
                    }
                }
            }
            val signature = engine.vault.signature(record.path)
            val keepRemoteSide = choice == ConflictChoice.KEEP_REMOTE ||
                (choice == ConflictChoice.KEEP_BOTH && local.isTombstone && !remote.isTombstone)
            val winning = resolutionMeta(
                record.path,
                local,
                remote,
                if (keepRemoteSide) ConflictChoice.KEEP_REMOTE else ConflictChoice.KEEP_LOCAL,
                node,
                now,
            ).copy(
                hash = if (signature == null) "" else sha256(engine.vault.readBytes(record.path)),
                size = signature?.size ?: 0L,
            )
            metaStore.set(winning)
            syncState.resolveConflict(record, choice, now)
            ConflictOutcome(RecoveryRestoreResult(1, 0, emptyList()), winning, extraMeta)
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            ConflictOutcome(RecoveryRestoreResult(0, 1, listOf(record.path)), null, null)
        }
    }

    private fun sha256(bytes: ByteArray): String =
        java.security.MessageDigest.getInstance("SHA-256")
            .digest(bytes).joinToString("") { "%02x".format(it) }

    private fun listDirectories(root: File, kind: RecoverySetKind, output: MutableList<RecoverySet>) {
        root.listFiles().orEmpty().filter { it.isDirectory }.forEach { directory ->
            val files = directory.walkTopDown().filter { it.isFile }.toList()
            if (files.isEmpty()) return@forEach
            output += RecoverySet(
                id = "${kind.name}-${directory.name}",
                kind = kind,
                directory = directory,
                createdAt = directory.lastModified(),
                fileCount = files.size,
                size = files.sumOf { it.length() },
            )
        }
    }

    private fun createSafetySnapshot() {
        val target = File(
            filesDir,
            "recovery-center/safety-${SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())}-${UUID.randomUUID().toString().take(6)}",
        )
        engine.exportVault(target)
        target.parentFile?.listFiles()?.filter { it.isDirectory }
            ?.sortedByDescending { it.name }
            ?.drop(3)
            ?.forEach { it.deleteRecursively() }
    }

    private suspend fun <T> vaultWrite(block: suspend () -> T): T {
        val gate = vaultGate
        return if (gate == null) block() else gate.withLock { block() }
    }

    private data class ConflictOutcome(
        val result: RecoveryRestoreResult,
        val winningMeta: FileMeta?,
        val extraMeta: FileMeta?,
    )
}
