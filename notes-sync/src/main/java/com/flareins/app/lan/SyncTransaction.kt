package com.flareins.app.lan

import com.flareins.app.data.RecordBaseStore
import com.flareins.app.data.SyncMetaStore
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Crash-safe rollback for one LAN sync pass. The three local state files
 * (causal metadata, the legacy hash baseline and record baselines) are
 * snapshotted into one journal before network work starts. A failed pass
 * restores the snapshot; a pass killed mid-flight restores it on the next
 * start, so a restart can never leave a half-advanced baseline behind.
 */
class SyncTransaction(
    private val journal: File,
    private val metaStore: SyncMetaStore,
    private val state: LanSyncState,
    private val recordBase: RecordBaseStore,
) {
    private val lock = Any()

    fun begin(): Snapshot = synchronized(lock) {
        recoverIfNeeded()
        val snapshot = Snapshot(
            meta = metaStore.load(),
            base = state.loadBase(),
            records = recordBase.snapshot(),
        )
        writeJournal(snapshot)
        snapshot
    }

    fun commit(snapshot: Snapshot) = synchronized(lock) {
        // Only discard the journal if nobody replaced it with a newer pass.
        if (snapshot == current()) journal.delete()
    }

    fun rollback(snapshot: Snapshot) = synchronized(lock) {
        restore(snapshot)
        journal.delete()
    }

    /** Finish a pass that crashed before it could commit or roll back. */
    fun recoverIfNeeded(): Boolean = synchronized(lock) {
        if (!journal.isFile) return false
        val snapshot = runCatching { readJournal() }.getOrNull()
        if (snapshot == null) {
            journal.delete()
            return false
        }
        restore(snapshot)
        journal.delete()
        true
    }

    private fun restore(snapshot: Snapshot) {
        metaStore.save(snapshot.meta)
        state.saveBase(snapshot.base)
        recordBase.restore(snapshot.records)
    }

    private fun current(): Snapshot? =
        if (!journal.isFile) null else runCatching { readJournal() }.getOrNull()

    private fun writeJournal(snapshot: Snapshot) {
        journal.parentFile?.mkdirs()
        val metas = JSONArray()
        snapshot.meta.metas.values.sortedBy { it.path }.forEach { metas.put(it.toJson()) }
        val peers = JSONObject()
        snapshot.meta.peerKnowledge.toSortedMap().forEach { (node, clock) -> peers.put(node, clock.toJson()) }
        val base = JSONObject()
        snapshot.base.toSortedMap().forEach { (path, hash) -> base.put(path, hash) }
        val records = JSONObject()
        snapshot.records.toSortedMap().forEach { (path, text) -> records.put(path, text) }
        val payload = JSONObject()
            .put("schema", 1)
            .put(
                "meta",
                JSONObject()
                    .put("metas", metas)
                    .put("peerKnowledge", peers)
                    .put("ownClock", snapshot.meta.ownClock.toJson()),
            )
            .put("base", base)
            .put("records", records)
            .toString()
        val temp = File(journal.parentFile, ".${journal.name}.tmp")
        temp.writeText(payload, Charsets.UTF_8)
        if (!temp.renameTo(journal)) {
            journal.writeText(payload, Charsets.UTF_8)
            temp.delete()
        }
    }

    private fun readJournal(): Snapshot {
        val json = JSONObject(journal.readText(Charsets.UTF_8))
        val metaJson = json.getJSONObject("meta")
        val metas = mutableMapOf<String, FileMeta>()
        metaJson.optJSONArray("metas")?.let { array ->
            for (index in 0 until array.length()) {
                FileMeta.from(array.getJSONObject(index))?.let { metas[it.path] = it }
            }
        }
        val peers = mutableMapOf<String, VectorClock>()
        metaJson.optJSONObject("peerKnowledge")?.let { obj ->
            obj.keys().forEach { node -> peers[node] = VectorClock.from(obj.optJSONObject(node)) }
        }
        val meta = SyncMetaStore.State(
            metas = metas,
            peerKnowledge = peers,
            ownClock = VectorClock.from(metaJson.optJSONObject("ownClock")),
        )
        val base = mutableMapOf<String, String>()
        json.optJSONObject("base")?.let { obj ->
            obj.keys().forEach { path -> base[path] = obj.optString(path) }
        }
        val records = mutableMapOf<String, String>()
        json.optJSONObject("records")?.let { obj ->
            obj.keys().forEach { path ->
                obj.optString(path).takeIf { it.isNotEmpty() }?.let { records[path] = it }
            }
        }
        return Snapshot(meta, base, records)
    }

    data class Snapshot(
        val meta: SyncMetaStore.State,
        val base: Map<String, String>,
        val records: Map<String, String>,
    )
}
