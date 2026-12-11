package com.flareins.app.lan

import com.flareins.app.data.NotesSyncSettings
import com.flareins.app.data.RecordBaseStore
import com.flareins.app.data.SyncMetaStore
import com.flareins.engine.Engine
import com.flareins.engine.VaultPathPolicy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Generic file-level sync: the causal clock pass and the two legacy passes.
 * Record-aware decisions stay in [RecordSyncEngine]; this class owns path
 * decisions, transfers, bulk-delete guards and progress reporting.
 */
class FileSyncEngine(
    private val engineProvider: () -> Engine,
    private val settings: NotesSyncSettings,
    private val files: LanFileOps,
    private val state: LanSyncState,
    private val metaStore: SyncMetaStore,
    private val recordBase: RecordBaseStore,
    private val recordMerger: RecordMerger?,
    private val recordSyncEngine: RecordSyncEngine,
    private val transfer: FileTransfer,
    private val auditSink: (String, String, String, VectorClock?, String?, String?) -> Unit,
    private val onConflictsChanged: () -> Unit,
    private val onProgress: (Int, Int) -> Unit,
) {
    private val engine: Engine get() = engineProvider()

    private fun audit(
        path: String,
        op: String,
        source: String = settings.lanClientId,
        vc: VectorClock? = null,
        hash: String? = null,
        detail: String? = null,
    ) = auditSink(path, op, source, vc, hash, detail)

    suspend fun syncClockAware(conn: LanConnection, list: Message.FileList): SyncSummary =
        withContext(Dispatchers.IO) {
            val node = settings.lanClientId
            val now = System.currentTimeMillis()
            list.knowledge?.let { metaStore.setPeerKnowledge("peer", it) }

            val localEntries = files.manifest()
            val localMetas = mutableMapOf<String, FileMeta>()
            val initialSync = state.loadBase().isEmpty()
            val remoteEntries = list.entries.filter { VaultPathPolicy.isSyncable(it.path) }
                .associateBy { it.path }
            // First sync preserves both sides and never deletes. A tombstone is
            // only meaningful once this device has a committed baseline.
            val remoteTombstones = if (initialSync) {
                emptyMap()
            } else {
                list.tombstones.filter { VaultPathPolicy.isSyncable(it.path) }
                    .associateBy { it.path }
            }
            val stored = metaStore.load()
            val localTombstones = if (initialSync) {
                mutableMapOf()
            } else {
                stored.metas
                    .filterValues { it.isTombstone && VaultPathPolicy.isSyncable(it.path) }
                    .toMutableMap()
            }

            if (!initialSync) {
                stored.metas.values
                    .filter { meta ->
                        !meta.isTombstone &&
                            meta.path !in localEntries &&
                            VaultPathPolicy.isSyncable(meta.path) &&
                            (settings.syncAttachmentsEnabled || VaultPathPolicy.isText(meta.path))
                    }
                    .forEach { missing ->
                        val tombstone = FileMeta(
                            path = missing.path,
                            state = FileState.DELETED,
                            vc = metaStore.nextClock(node),
                            hash = "",
                            size = 0L,
                            updatedBy = node,
                            updatedAt = now,
                        )
                        metaStore.set(tombstone)
                        localTombstones[missing.path] = tombstone
                    }
            }

            for ((path, entry) in localEntries) {
                val result = reconcileLocalMeta(
                    path = path,
                    hash = entry.hash,
                    size = engine.vault.signature(path)?.size ?: 0L,
                    existing = stored.metas[path],
                    node = node,
                    now = now,
                    nextClock = { metaStore.nextClock(node) },
                )
                if (result.changed) metaStore.set(result.meta)
                localMetas[path] = result.meta
            }

            fun remoteMeta(entry: FileEntry): FileMeta = FileMeta(
                path = entry.path,
                state = entry.state ?: FileState.LIVE,
                vc = entry.vc ?: VectorClock(),
                hash = entry.hash,
                size = engine.vault.signature(entry.path)?.size ?: 0L,
                updatedBy = entry.updatedBy ?: "peer",
                updatedAt = entry.mtime,
            )

            var uploaded = 0
            var downloaded = 0
            var deleted = 0
            var conflicts = 0
            val paths = (localEntries.keys + remoteEntries.keys + remoteTombstones.keys + localTombstones.keys)
                .distinct()
                .sorted()
            val remoteMetas = paths.associateWith { path ->
                remoteEntries[path]?.let(::remoteMeta)
                    ?: remoteTombstones[path]?.let(::remoteMeta)
            }
            val base = state.loadBase().toMutableMap()
            // A peer that has never seen a tombstone journal must fetch it
            // before the record merge, or its first upload could resurrect
            // records that the other side already deleted.
            recordMerger?.journalPaths()?.forEach { journal ->
                val remote = remoteEntries[journal] ?: return@forEach
                if (engine.vault.exists(journal)) return@forEach
                val downloadedNow = runCatching { transfer.download(conn, remote) }.isSuccess
                if (downloadedNow) {
                    metaStore.set(remoteMeta(remote))
                    base[journal] = remote.hash
                }
            }
            val recordStats = recordSyncEngine.merge(
                conn = conn,
                paths = paths,
                localEntries = localEntries,
                remoteEntries = remoteEntries,
                localMetas = localMetas,
                localTombstones = localTombstones,
                remoteMetas = remoteMetas,
                base = base,
                node = node,
                now = now,
            )
            uploaded += recordStats.uploaded
            downloaded += recordStats.downloaded
            deleted += recordStats.deleted
            val decisions = paths.associateWith { path ->
                if (path in recordStats.handled) return@associateWith null
                val remote = remoteMetas[path] ?: return@associateWith null
                decideSync(
                    localMetas[path] ?: localTombstones[path],
                    remote,
                    base[path],
                )
            }
            val causalDeletes = paths.filter { path ->
                localEntries.containsKey(path) &&
                    remoteEntries[path] == null &&
                    remoteTombstones[path] != null &&
                    decisions[path] == SyncDecision.ApplyRemote
            }
            val bulkDelete = causalDeletes.size >= BULK_DELETE_MIN_FILES &&
                causalDeletes.size * 100 >= maxOf(localEntries.size, 1) * BULK_DELETE_PERCENT
            val protectedDeletes = if (bulkDelete) causalDeletes.toSet() else emptySet()
            files.snapshot(
                paths.filter { path ->
                    decisions[path] == SyncDecision.ApplyRemote &&
                        localEntries.containsKey(path) &&
                        path !in protectedDeletes
                },
            )

            for (path in paths) {
                val entry = localEntries[path]
                val mine = localMetas[path] ?: localTombstones[path]
                val theirs = remoteMetas[path]
                if (theirs == null) {
                    if (mine != null && !mine.isTombstone && entry != null) {
                        val conflict = transfer.uploadOrChunk(conn, entry, null, vc = mine.vc, base = base)
                        if (conflict == null) {
                            metaStore.set(mine)
                            uploaded++
                        } else {
                            conflicts++
                        }
                    }
                    continue
                }
                if (path in protectedDeletes) {
                    val copy = transfer.preserveDeleteConflict(path, entry, now)
                    state.addConflict(
                        SyncConflictRecord(
                            path = path,
                            conflictPath = copy,
                            kind = "bulk-delete-guard",
                            localHash = entry?.hash,
                            remoteHash = theirs.hash,
                            localMtime = entry?.mtime,
                            remoteMtime = theirs.updatedAt,
                            createdAt = now,
                            localVc = mine?.vc,
                            remoteVc = theirs.vc,
                            localState = mine?.state,
                            remoteState = theirs.state,
                            conflictType = ConflictType.DELETE_MODIFY,
                        ),
                    )
                    conflicts++
                    continue
                }
                when (val decision = decisions[path]) {
                    null -> continue
                    SyncDecision.SkipIdentical -> {
                        if (mine != null) {
                            metaStore.set(mine.copy(vc = mine.vc.merge(theirs.vc)))
                        }
                        base[path] = theirs.hash
                    }
                    SyncDecision.ApplyRemote -> {
                        val remote = remoteEntries[path]
                        if (remote != null) {
                            transfer.download(conn, remote)
                            metaStore.set(
                                theirs.copy(
                                    size = engine.vault.signature(path)?.size ?: 0L,
                                ),
                            )
                            base[path] = remote.hash
                            audit(path, "put", source = "peer", vc = theirs.vc, hash = theirs.hash)
                            downloaded++
                        } else {
                            if (entry != null && engine.vault.exists(path)) {
                                transfer.deleteLocal(path, base)
                                audit(path, "delete", source = "peer", vc = theirs.vc)
                                deleted++
                            }
                            metaStore.set(theirs)
                        }
                    }
                    SyncDecision.ApplyLocal -> {
                        val winning = mine ?: continue
                        if (winning.isTombstone) {
                            val deletedRemote = transfer.deleteRemote(
                                conn, path, "", base = base,
                                vc = winning.vc,
                            )
                            if (deletedRemote) deleted++ else conflicts++
                        } else if (entry != null) {
                            val conflict = transfer.uploadOrChunk(conn, entry, null, vc = winning.vc, base = base)
                            if (conflict == null) {
                                metaStore.set(winning)
                                audit(path, "put", vc = winning.vc, hash = winning.hash)
                                uploaded++
                            } else {
                                conflicts++
                            }
                        }
                    }
                    is SyncDecision.MergeTombstone -> metaStore.set(decision.meta)
                    is SyncDecision.Conflict -> {
                        val localCopy = if (mine != null && !mine.isTombstone && entry != null) {
                            val copy = files.conflictPath(path)
                            runCatching {
                                transfer.preserveLocalConflict(entry, copy)
                                val copied = engine.vault.readBytes(copy)
                                val localMeta = reconcileLocalMeta(
                                    path = copy,
                                    hash = files.sha256Hex(copied),
                                    size = copied.size.toLong(),
                                    existing = metaStore.meta(copy),
                                    node = node,
                                    now = now,
                                    nextClock = { metaStore.nextClock(node) },
                                )
                                metaStore.set(localMeta.meta)
                                copy
                            }.getOrNull()
                        } else null
                        val remoteLive = remoteEntries[path]
                        val remoteCopy = if (remoteLive != null) {
                            transfer.preserveRemoteConflict(conn, remoteLive, now)
                        } else null
                        state.addConflict(
                            SyncConflictRecord(
                                path = path,
                                conflictPath = localCopy,
                                remoteConflictPath = remoteCopy,
                                kind = decision.type.raw,
                                localHash = mine?.hash,
                                remoteHash = theirs?.hash,
                                localMtime = mine?.updatedAt,
                                remoteMtime = theirs?.updatedAt,
                                createdAt = now,
                                localVc = mine?.vc,
                                remoteVc = theirs?.vc,
                                localState = mine?.state,
                                remoteState = theirs?.state,
                                conflictType = decision.type,
                            ),
                        )
                        audit(path, "conflict", source = "peer", vc = theirs.vc, detail = decision.reason)
                        conflicts++
                    }
                }
            }
            audit("sync", "sync", detail = "causal pass")
            onConflictsChanged()
            state.saveBase(base)
            if (recordMerger != null) {
                val conflictPaths = state.loadConflicts()
                    .filterNot { it.resolved }
                    .mapTo(mutableSetOf()) { it.path }
                (localEntries.keys + remoteEntries.keys).forEach { path ->
                    if (!recordMerger.handles(path) || path in conflictPaths) return@forEach
                    if (!engine.vault.exists(path)) return@forEach
                    runCatching { engine.vault.read(path) }.getOrNull()
                        ?.let { recordBase.save(path, it) }
                }
            }
            SyncSummary(uploaded, downloaded, deleted, conflicts)
        }

    suspend fun syncBidirectional(
        conn: LanConnection,
        remoteEntries: List<FileEntry>,
    ): SyncSummary {
        val local = files.manifest()
        val remote = remoteEntries
            .filter { settings.syncAttachmentsEnabled || !it.binary }
            .associateBy { it.path }
        val now = System.currentTimeMillis()
        val base = state.loadBase()
        val paths = (local.keys + remote.keys + base.keys).sorted()
        files.snapshot(
            paths.filter { path ->
                val localEntry = local[path] ?: return@filter false
                remote[path]?.hash != localEntry.hash
            },
        )
        val remoteDeletes = paths.filter { local.containsKey(it) && !remote.containsKey(it) }
        val bulkDelete = remoteDeletes.size >= BULK_DELETE_MIN_FILES &&
            remoteDeletes.size * 100 >= maxOf(local.size, 1) * BULK_DELETE_PERCENT
        val protectedDeletes = if (bulkDelete) remoteDeletes.toSet() else emptySet()
        var uploaded = 0
        var downloaded = 0
        var deleted = 0
        var conflicts = 0

        for ((index, path) in paths.withIndex()) {
            onProgress(index + 1, paths.size)
            val localEntry = local[path]
            val remoteEntry = remote[path]
            val baseHash = base[path]
            val localHash = localEntry?.hash
            val remoteHash = remoteEntry?.hash

            when {
                localHash == remoteHash -> {
                    updateBase(base, path, remoteHash)
                }

                localHash == null && remoteEntry != null -> {
                    when {
                        baseHash == null -> {
                            transfer.download(conn, remoteEntry)
                            base[path] = remoteEntry.hash
                            downloaded++
                        }
                        baseHash == remoteHash -> {
                            if (transfer.deleteRemote(conn, path, baseHash, base)) {
                                deleted++
                            } else {
                                conflicts++
                            }
                        }
                        else -> {
                            transfer.download(conn, remoteEntry)
                            base[path] = remoteEntry.hash
                            downloaded++
                            transfer.recordConflict(path, null, "delete-vs-modify", null, remoteHash)
                            conflicts++
                        }
                    }
                }

                localEntry != null && remoteEntry == null -> {
                    when {
                        baseHash == null -> {
                            transfer.upload(conn, localEntry, null, base)
                            uploaded++
                        }
                        baseHash == localHash -> {
                            if (path in protectedDeletes) {
                                val copy = transfer.preserveDeleteConflict(path, localEntry, now)
                                transfer.recordConflict(
                                    path = path,
                                    conflictPath = copy,
                                    kind = "bulk-delete-guard",
                                    localHash = localHash,
                                    remoteHash = null,
                                    localState = FileState.LIVE,
                                    remoteState = FileState.DELETED,
                                    conflictType = ConflictType.DELETE_MODIFY,
                                )
                                conflicts++
                            } else {
                                transfer.deleteLocal(path, base)
                                deleted++
                            }
                        }
                        else -> {
                            // Desktop deleted while the phone has edits: keep both and
                            // let the user decide instead of resurrecting the deletion.
                            val copy = transfer.preserveDeleteConflict(path, localEntry, now)
                            transfer.recordConflict(
                                path = path,
                                conflictPath = copy,
                                kind = "delete-vs-modify",
                                localHash = localHash,
                                remoteHash = null,
                                localState = FileState.LIVE,
                                remoteState = FileState.DELETED,
                                conflictType = ConflictType.DELETE_MODIFY,
                            )
                            conflicts++
                        }
                    }
                }

                localEntry != null && remoteEntry != null -> {
                    when {
                        baseHash == localHash -> {
                            transfer.download(conn, remoteEntry)
                            base[path] = remoteEntry.hash
                            downloaded++
                        }
                        baseHash == remoteHash -> {
                            val conflict = transfer.upload(conn, localEntry, baseHash, base)
                            if (conflict != null) {
                                conflicts++
                            } else {
                                uploaded++
                            }
                        }
                        else -> {
                            val conflict = transfer.upload(conn, localEntry, baseHash, base)
                            if (conflict != null) conflicts++ else uploaded++
                        }
                    }
                }
            }
            state.saveBase(base)
        }

        onConflictsChanged()
        return SyncSummary(uploaded, downloaded, deleted, conflicts)
    }

    suspend fun syncPullOnly(
        conn: LanConnection,
        remoteEntries: List<FileEntry>,
    ): SyncSummary {
        val local = files.manifest()
        val base = state.loadBase()
        var downloaded = 0
        for (entry in remoteEntries.filter { settings.syncAttachmentsEnabled || !it.binary }) {
            if (local[entry.path]?.hash == entry.hash) {
                updateBase(base, entry.path, entry.hash)
                continue
            }
            transfer.download(conn, entry, preserveLocalConflict = true)
            base[entry.path] = entry.hash
            state.saveBase(base)
            downloaded++
        }
        return SyncSummary(downloaded = downloaded)
    }

    private fun updateBase(base: MutableMap<String, String>, path: String, hash: String?) {
        if (hash == null) base.remove(path) else base[path] = hash
    }

    private companion object {
        const val BULK_DELETE_MIN_FILES = 3
        const val BULK_DELETE_PERCENT = 25
    }
}
