package com.flareins.app.data

import android.content.Context
import com.flareins.app.lan.ConflictChoice
import com.flareins.app.lan.FileMeta
import com.flareins.app.lan.FileState
import com.flareins.app.lan.LanSyncState
import com.flareins.app.lan.SyncConflictRecord
import com.flareins.app.lan.resolutionMeta
import com.flareins.engine.Engine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.nio.file.Files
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
    private val nodeId: () -> String = { "android" },
    private val vaultGate: Mutex? = null,
) {
    private val appContext = context.applicationContext
    private val engine: Engine get() = engineProvider()

    suspend fun list(): List<RecoverySet> = withContext(Dispatchers.IO) {
        val root = engine.vault.root
        val result = mutableListOf<RecoverySet>()
        listDirectories(File(root, ".flareins/sync-snapshots"), RecoverySetKind.SYNC_SNAPSHOT, result)
        listDirectories(File(root, ".flareins/sync-trash"), RecoverySetKind.SYNC_TRASH, result)
        File(root, ".flareins/recovery").listFiles().orEmpty()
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
                        if (Files.isSymbolicLink(source.toPath())) {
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
                        val source = engine.vault.resolver.resolve(sourcePath)
                        source.inputStream().use { input ->
                            engine.vault.writeBytes(input, conflict.path)
                        }
                    }
                    restored++
                    restoredConflicts += conflict
                    if (conflict.remoteHash == null) {
                        syncBase.remove(conflict.path)
                    } else {
                        syncBase[conflict.path] = conflict.remoteHash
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

    /**
     * Resolves a conflict with an explicit user choice. Legacy records without
     * version vectors fall back to copying the recovery copy over the live file.
     */
    suspend fun resolveConflict(
        record: SyncConflictRecord,
        choice: ConflictChoice,
    ): RecoveryRestoreResult {
        val outcome = vaultWrite {
            resolveConflictUnlocked(record, choice)
        }
        outcome.winningMeta?.let { winning ->
            onConflictResolved(winning)
            onConflictsChanged()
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
                finishConflict(record, choice)
                restored++
            } else {
                failed.addAll(result.failedPaths)
            }
        }
        RecoveryRestoreResult(restored, failed.size, failed.take(20))
    }

    /** Forgets a conflict after resolution; keeps the copy only for "keep both". */
    suspend fun finishConflict(record: SyncConflictRecord, choice: ConflictChoice) = withContext(Dispatchers.IO) {
        if (choice != ConflictChoice.KEEP_BOTH) {
            record.conflictPath?.let { path ->
                runCatching {
                    if (engine.vault.exists(path)) engine.vault.remove(path)
                    val copy = File(engine.vault.root, path)
                    val sidecar = File(copy.parentFile ?: engine.vault.root, "${copy.name}.meta.json")
                    if (sidecar.exists()) sidecar.delete()
                }
            }
        }
        LanSyncState(appContext).removeConflicts(listOf(record))
        onConflictsChanged()
    }

    private suspend fun resolveConflictUnlocked(
        record: SyncConflictRecord,
        choice: ConflictChoice,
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
        var failed = 0
        try {
            if (choice == ConflictChoice.KEEP_LOCAL && record.conflictPath != null) {
                val copy = ConflictCopyStore.read(engine, record.conflictPath!!)
                if (copy != null) {
                    engine.vault.writeBytes(copy.content.inputStream(), record.path)
                } else {
                    val source = engine.vault.resolver.resolve(record.conflictPath!!)
                    source.inputStream().use { input -> engine.vault.writeBytes(input, record.path) }
                }
            } else if (choice == ConflictChoice.KEEP_REMOTE && remote.isTombstone) {
                if (engine.vault.exists(record.path)) {
                    if (record.path.endsWith(".md")) engine.purgeNote(record.path)
                    else engine.vault.remove(record.path)
                }
            }
            val live = File(engine.vault.root, record.path)
            val winning = resolutionMeta(record.path, local, remote, choice, node, now)
                .copy(hash = if (live.isFile) sha256File(live) else "", size = if (live.isFile) live.length() else 0L)
            metaStore.set(winning)
            syncState.resolveConflict(record, choice, now)
            ConflictOutcome(RecoveryRestoreResult(1, 0, emptyList()), winning)
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            failed = 1
            ConflictOutcome(RecoveryRestoreResult(0, 1, listOf(record.path)), null)
        }
    }

    private fun sha256File(file: File): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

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
    )
}
