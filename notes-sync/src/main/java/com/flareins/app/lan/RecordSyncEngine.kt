package com.flareins.app.lan

import com.flareins.app.data.RecordBaseStore
import com.flareins.app.data.SyncMetaStore
import com.flareins.engine.Engine
import kotlinx.coroutines.CancellationException

/**
 * Record-aware merge pass for tasks, check-ins and accounting. It runs before
 * the generic file decisions so a deterministic record merge can publish a
 * dominating version instead of creating a file conflict copy.
 */
class RecordSyncEngine(
    private val engineProvider: () -> Engine,
    private val files: LanFileOps,
    private val metaStore: SyncMetaStore,
    private val recordBase: RecordBaseStore,
    private val recordMerger: RecordMerger?,
    private val uploadRecord: suspend (LanConnection, LanFileOps.Entry, VectorClock) -> Boolean,
    private val download: suspend (LanConnection, FileEntry, Boolean) -> Unit,
    private val deleteLocal: (String, MutableMap<String, String>) -> Unit,
    private val deleteRemote: suspend (
        LanConnection,
        String,
        String,
        MutableMap<String, String>,
        VectorClock?,
    ) -> Boolean,
) {
    private val engine: Engine get() = engineProvider()

    data class Stats(
        val uploaded: Int = 0,
        val downloaded: Int = 0,
        val deleted: Int = 0,
        val handled: Set<String> = emptySet(),
    )

    suspend fun merge(
        conn: LanConnection,
        paths: List<String>,
        localEntries: Map<String, LanFileOps.Entry>,
        remoteEntries: Map<String, FileEntry>,
        localMetas: Map<String, FileMeta>,
        localTombstones: Map<String, FileMeta>,
        remoteMetas: Map<String, FileMeta?>,
        base: MutableMap<String, String>,
        node: String,
        now: Long,
    ): Stats {
        val merger = recordMerger ?: return Stats()
        var uploaded = 0
        var downloaded = 0
        var deleted = 0
        val handled = mutableSetOf<String>()
        for (path in paths) {
            if (!merger.handles(path)) continue
            val local = localEntries[path]
            val remote = remoteEntries[path]
            val mine = localMetas[path] ?: localTombstones[path]
            val theirs = remoteMetas[path]

            if (local != null && remote != null) {
                if (local.hash == remote.hash) {
                    runCatching { engine.vault.read(path) }.getOrNull()
                        ?.let { recordBase.save(path, it) }
                    continue
                }
                val response = fetchContent(conn, remote) ?: continue
                val localText = runCatching { engine.vault.read(path) }.getOrNull() ?: continue
                val merged = runCatching {
                    merger.merge(path, recordBase.load(path), localText, response)
                }.getOrNull() ?: continue
                val mergedBytes = merged.toByteArray(Charsets.UTF_8)
                val mergedHash = files.sha256Hex(mergedBytes)
                val mergedVc = (mine?.vc ?: VectorClock())
                    .merge(theirs?.vc ?: VectorClock())
                    .merge(metaStore.nextClock(node))
                if (mergedHash != local.hash) {
                    writeText(path, merged)
                    downloaded++
                }
                val meta = liveMeta(path, mergedHash, mergedBytes.size.toLong(), mergedVc, node, now)
                if (mergedHash == remote.hash) {
                    metaStore.set(meta)
                    base[path] = mergedHash
                } else if (!uploadRecord(conn, LanFileOps.Entry(path, mergedHash, mtime(path, now), false), mergedVc)) {
                    continue
                } else {
                    metaStore.set(meta)
                    base[path] = mergedHash
                    uploaded++
                }
                recordBase.save(path, merged)
                handled += path
                continue
            }

            if (local != null && theirs?.isTombstone == true) {
                if (base[path] == local.hash) {
                    deleteLocal(path, base)
                    recordBase.remove(path)
                    deleted++
                } else {
                    val mergedVc = (mine?.vc ?: VectorClock())
                        .merge(theirs.vc)
                        .merge(metaStore.nextClock(node))
                    if (!uploadRecord(conn, local, mergedVc)) continue
                    metaStore.set(
                        liveMeta(path, local.hash, engine.vault.signature(path)?.size ?: 0L, mergedVc, node, now),
                    )
                    base[path] = local.hash
                    runCatching { engine.vault.read(path) }.getOrNull()
                        ?.let { recordBase.save(path, it) }
                    uploaded++
                }
                handled += path
                continue
            }

            if (remote != null && mine?.isTombstone == true) {
                if (base[path] == remote.hash) {
                    val removed = runCatching {
                        deleteRemote(conn, path, base[path].orEmpty(), base, mine.vc)
                    }.getOrDefault(false)
                    if (removed) {
                        recordBase.remove(path)
                        deleted++
                        handled += path
                    }
                } else {
                    download(conn, remote, false)
                    val mergedVc = mine.vc
                        .merge(theirs?.vc ?: VectorClock())
                        .merge(metaStore.nextClock(node))
                    metaStore.set(
                        liveMeta(
                            path,
                            remote.hash,
                            engine.vault.signature(path)?.size ?: 0L,
                            mergedVc,
                            node,
                            now,
                        ),
                    )
                    base[path] = remote.hash
                    runCatching { engine.vault.read(path) }.getOrNull()
                        ?.let { recordBase.save(path, it) }
                    downloaded++
                    handled += path
                }
            }
        }
        return Stats(uploaded = uploaded, downloaded = downloaded, deleted = deleted, handled = handled)
    }

    private suspend fun fetchContent(conn: LanConnection, remote: FileEntry): String? {
        val response = runCatching {
            conn.request(Message.FileRequest(remote.path), timeoutMs = 30_000)
        }.getOrNull()
        if (response !is Message.FileContent ||
            response.path != remote.path ||
            response.hash != remote.hash ||
            response.encoding == "base64"
        ) {
            return null
        }
        return response.content
    }

    private fun liveMeta(
        path: String,
        hash: String,
        size: Long,
        vc: VectorClock,
        node: String,
        now: Long,
    ): FileMeta = FileMeta(
        path = path,
        state = FileState.LIVE,
        vc = vc,
        hash = hash,
        size = size,
        updatedBy = node,
        updatedAt = now,
    )

    private fun mtime(path: String, fallback: Long): Long =
        engine.vault.signature(path)?.mtimeMs ?: fallback

    private fun writeText(path: String, text: String) {
        if (engine.vault.exists(path)) engine.updateNote(path, text)
        else engine.createNote(path, text)
    }
}
