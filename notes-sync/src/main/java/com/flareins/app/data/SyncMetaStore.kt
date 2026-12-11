package com.flareins.app.data

import android.content.Context
import com.flareins.app.lan.FileMeta
import com.flareins.app.lan.FileState
import com.flareins.app.lan.VectorClock
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Causal metadata for the LAN sync engine: one entry per path, including
 * tombstones, plus the last known vector clock of each paired device.
 * Stored separately from the legacy hash baseline so existing installs keep
 * their sync state and can fall back to baseHash comparison.
 */
class SyncMetaStore(context: Context) {
    private val file = File(context.filesDir, "lan/sync-meta.json").apply { parentFile?.mkdirs() }
    private val lock = Any()

    data class State(
        val metas: Map<String, FileMeta> = emptyMap(),
        val peerKnowledge: Map<String, VectorClock> = emptyMap(),
        val ownClock: VectorClock = VectorClock(),
    )

    fun load(): State = synchronized(lock) {
        if (!file.isFile) return State()
        runCatching {
            val json = JSONObject(file.readText())
            val metas = mutableMapOf<String, FileMeta>()
            json.optJSONArray("metas")?.let { array ->
                (0 until array.length()).forEach { index ->
                    FileMeta.from(array.getJSONObject(index))?.let { metas[it.path] = it }
                }
            }
            val peers = mutableMapOf<String, VectorClock>()
            json.optJSONObject("peerKnowledge")?.let { obj ->
                obj.keys().forEach { node -> peers[node] = VectorClock.from(obj.optJSONObject(node)) }
            }
            val own = VectorClock.from(json.optJSONObject("ownClock"))
            State(metas, peers, own)
        }.getOrDefault(State())
    }

    fun save(state: State) = synchronized(lock) {
        val array = JSONArray()
        state.metas.values.sortedBy { it.path }.forEach { array.put(it.toJson()) }
        val peers = JSONObject()
        state.peerKnowledge.toSortedMap().forEach { (node, clock) -> peers.put(node, clock.toJson()) }
        val payload = JSONObject()
            .put("schema", 1)
            .put("metas", array)
            .put("peerKnowledge", peers)
            .put("ownClock", state.ownClock.toJson())
            .toString()
        val temp = File(file.parentFile, ".${file.name}.tmp")
        temp.writeText(payload, Charsets.UTF_8)
        if (!temp.renameTo(file)) {
            file.writeText(payload, Charsets.UTF_8)
            temp.delete()
        }
    }

    fun meta(path: String): FileMeta? = load().metas[path]

    fun set(meta: FileMeta) {
        val state = load()
        save(state.copy(metas = state.metas + (meta.path to meta)))
    }

    fun remove(path: String) {
        val state = load()
        save(state.copy(metas = state.metas - path))
    }

    /** Records a delete as an event so it cannot be resurrected by a later manifest. */
    fun tombstone(path: String, clock: VectorClock, node: String, now: Long) {
        set(
            FileMeta(
                path = path,
                state = FileState.DELETED,
                vc = clock,
                hash = "",
                size = 0L,
                updatedBy = node,
                updatedAt = now,
            ),
        )
    }

    fun ownClock(): VectorClock = load().ownClock

    fun setOwnClock(clock: VectorClock) {
        val state = load()
        save(state.copy(ownClock = clock))
    }

    /** Increments this device's component once and persists it. */
    fun nextClock(node: String): VectorClock {
        val next = ownClock().increment(node)
        setOwnClock(next)
        return next
    }

    fun setPeerKnowledge(node: String, clock: VectorClock) {
        val state = load()
        save(state.copy(peerKnowledge = state.peerKnowledge + (node to clock)))
    }

    /**
     * Tombstones are collected only when every peer has seen them (minVV) and
     * the grace period has passed. Live files are never collected. A peer that
     * stays away longer than the grace period must do a full resync instead of
     * relying on old tombstones.
     */
    fun collectTombstones(minKnowledge: VectorClock, graceCutoff: Long): Int {
        val state = load()
        val removed = state.metas.values.filter { meta ->
            meta.isTombstone &&
                meta.vc.leq(minKnowledge) &&
                meta.updatedAt <= graceCutoff
        }.map { it.path }.toSet()
        if (removed.isNotEmpty()) {
            save(state.copy(metas = state.metas.filterKeys { it !in removed }))
        }
        return removed.size
    }

    fun tombstones(): List<FileMeta> = load().metas.values.filter { it.isTombstone }
}
