package com.flareins.app.lan

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class SyncConflictRecord(
    val path: String,
    /** Hidden JSON copy of the local version. */
    val conflictPath: String?,
    /**
     * Hidden JSON copy of the remote version, captured while both sides were
     * connected so keep-remote can be resolved offline.
     */
    val remoteConflictPath: String? = null,
    val kind: String,
    val localHash: String?,
    val remoteHash: String?,
    /** Last-modified time of each side at capture, epoch millis. */
    val localMtime: Long? = null,
    val remoteMtime: Long? = null,
    val createdAt: Long,
    /** Causal metadata for deterministic conflict resolution; optional for legacy records. */
    val localVc: VectorClock? = null,
    val remoteVc: VectorClock? = null,
    val localState: FileState? = null,
    val remoteState: FileState? = null,
    val conflictType: ConflictType? = null,
    val resolved: Boolean = false,
    val resolution: ConflictChoice? = null,
    val resolvedAt: Long? = null,
)

data class SyncSummary(
    val uploaded: Int = 0,
    val downloaded: Int = 0,
    val deleted: Int = 0,
    val conflicts: Int = 0,
)
/** Persisted, restart-safe description of the last LAN sync. */
data class LanSyncMeta(
    val at: Long = 0L,
    val ok: Boolean = false,
    val message: String = "",
    val device: String? = null,
    val summary: SyncSummary? = null,
    val clock: Map<String, Long> = emptyMap(),
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("at", at)
        put("ok", ok)
        put("message", message)
        put("device", device ?: "")
        put("clock", JSONObject().apply { clock.toSortedMap().forEach { (k, v) -> put(k, v) } })
        summary?.let {
            put(
                "summary",
                JSONObject().apply {
                    put("uploaded", it.uploaded)
                    put("downloaded", it.downloaded)
                    put("deleted", it.deleted)
                    put("conflicts", it.conflicts)
                },
            )
        }
    }

    companion object {
        fun from(raw: String?): LanSyncMeta {
            if (raw.isNullOrBlank()) return LanSyncMeta()
            return runCatching {
                val json = JSONObject(raw)
                val summaryJson = json.optJSONObject("summary")
                val clockJson = json.optJSONObject("clock")
                LanSyncMeta(
                    at = json.optLong("at"),
                    ok = json.optBoolean("ok"),
                    message = json.optString("message"),
                    device = json.optString("device").takeIf { it.isNotBlank() },
                    summary = if (summaryJson == null) null else SyncSummary(
                        uploaded = summaryJson.optInt("uploaded"),
                        downloaded = summaryJson.optInt("downloaded"),
                        deleted = summaryJson.optInt("deleted"),
                        conflicts = summaryJson.optInt("conflicts"),
                    ),
                    clock = buildMap {
                        clockJson?.keys()?.forEach { node -> put(node, clockJson.optLong(node)) }
                    },
                )
            }.getOrDefault(LanSyncMeta())
        }
    }
}

/** Persists the last converged hashes and visible conflict records across disconnects. */
class LanSyncState(context: Context) {
    private val directory = File(context.filesDir, "lan").apply { mkdirs() }
    private val baseFile = File(directory, "sync-base.json")
    private val conflictsFile = File(directory, "conflicts.json")
    private val lock = Any()

    fun loadBase(): MutableMap<String, String> = synchronized(lock) {
        val result = mutableMapOf<String, String>()
        if (!baseFile.isFile) return result
        runCatching {
            val json = JSONObject(baseFile.readText())
            val files = json.optJSONObject("files") ?: return result
            files.keys().forEach { path -> result[path] = files.getString(path) }
        }
        result
    }

    fun saveBase(base: Map<String, String>) = synchronized(lock) {
        val files = JSONObject()
        base.toSortedMap().forEach { (path, hash) -> files.put(path, hash) }
        val existing = runCatching { JSONObject(baseFile.readText()) }.getOrNull()
        val json = JSONObject().put("version", 1).put("files", files)
        existing?.optLong("lastAutoSyncAt", 0L)?.let { json.put("lastAutoSyncAt", it) }
        writeAtomic(baseFile, json.toString())
    }

    /**
     * TTL coalescer for automatic sync triggers. Uses a monotonic clamp so a
     * user clock change cannot re-enable a burst of network callbacks.
     */
    fun tryAcquireAutoSync(
        now: Long = System.currentTimeMillis(),
        minIntervalMs: Long = 30_000L,
    ): Boolean = synchronized(lock) {
        val json = runCatching { JSONObject(baseFile.readText()) }.getOrNull() ?: JSONObject()
        val last = json.optLong("lastAutoSyncAt", 0L)
        val effective = maxOf(last, now)
        if (effective - last < minIntervalMs) return false
        json.put("version", 1).put("lastAutoSyncAt", effective)
        writeAtomic(baseFile, json.toString())
        true
    }

    fun updateBase(path: String, hash: String?) = synchronized(lock) {
        val base = loadBase()
        if (hash == null) base.remove(path) else base[path] = hash
        saveBase(base)
    }

    fun loadConflicts(): List<SyncConflictRecord> = synchronized(lock) {
        if (!conflictsFile.isFile) return emptyList()
        runCatching {
            val array = JSONArray(conflictsFile.readText())
            (0 until array.length()).map { index ->
                val item = array.getJSONObject(index)
                SyncConflictRecord(
                    path = item.getString("path"),
                    conflictPath = item.optString("conflictPath").takeIf { it.isNotEmpty() },
                    remoteConflictPath = item.optString("remoteConflictPath").takeIf { it.isNotEmpty() },
                    kind = item.getString("kind"),
                    localHash = item.optString("localHash").takeIf { it.isNotEmpty() },
                    remoteHash = item.optString("remoteHash").takeIf { it.isNotEmpty() },
                    localMtime = item.optLong("localMtime", 0L).takeIf { it > 0L },
                    remoteMtime = item.optLong("remoteMtime", 0L).takeIf { it > 0L },
                    createdAt = item.optLong("createdAt"),
                    localVc = item.optJSONObject("localVc")?.let { VectorClock.from(it) },
                    remoteVc = item.optJSONObject("remoteVc")?.let { VectorClock.from(it) },
                    localState = item.optString("localState").takeIf { it.isNotEmpty() }
                        ?.let { FileState.from(it) },
                    remoteState = item.optString("remoteState").takeIf { it.isNotEmpty() }
                        ?.let { FileState.from(it) },
                    conflictType = item.optString("conflictType").takeIf { it.isNotEmpty() }
                        ?.let { ConflictType.from(it) },
                    resolved = item.optBoolean("resolved"),
                    resolution = item.optString("resolution").takeIf { it.isNotEmpty() }
                        ?.let { ConflictChoice.from(it) },
                    resolvedAt = item.optLong("resolvedAt", 0L).takeIf { it > 0L },
                )
            }
        }.getOrDefault(emptyList())
    }

    /** Rewrites legacy conflict-copy paths after migration to JSON. */
    fun replaceConflictPath(from: String, to: String) = synchronized(lock) {
        val updated = loadConflicts().map { record ->
            if (record.conflictPath == from) record.copy(conflictPath = to) else record
        }
        if (updated.isNotEmpty()) saveConflicts(updated)
    }

    fun addConflict(conflict: SyncConflictRecord) = synchronized(lock) {
        val conflicts = (loadConflicts() + conflict)
            .distinctBy { listOf(it.path, it.conflictPath, it.kind, it.localHash, it.remoteHash) }
            .takeLast(100)
        saveConflicts(conflicts)
    }

    /** Marks a conflict resolved instead of deleting it, keeping an audit trail. */
    fun resolveConflict(record: SyncConflictRecord, choice: ConflictChoice, now: Long) =
        synchronized(lock) {
            val updated = loadConflicts().map { existing ->
                if (conflictKey(existing) == conflictKey(record)) {
                    existing.copy(resolved = true, resolution = choice, resolvedAt = now)
                } else existing
            }
            saveConflicts(updated)
        }

    fun clearConflicts() = synchronized(lock) {
        saveConflicts(emptyList())
    }

    fun removeConflicts(conflicts: Collection<SyncConflictRecord>) = synchronized(lock) {
        val keys = conflicts.map(::conflictKey).toSet()
        saveConflicts(loadConflicts().filterNot { conflictKey(it) in keys })
    }

    private fun saveConflicts(conflicts: List<SyncConflictRecord>) = synchronized(lock) {
        val array = JSONArray()
        conflicts.forEach { conflict ->
            array.put(JSONObject().apply {
                put("path", conflict.path)
                conflict.conflictPath?.let { put("conflictPath", it) }
                conflict.remoteConflictPath?.let { put("remoteConflictPath", it) }
                put("kind", conflict.kind)
                conflict.localHash?.let { put("localHash", it) }
                conflict.remoteHash?.let { put("remoteHash", it) }
                conflict.localMtime?.let { put("localMtime", it) }
                conflict.remoteMtime?.let { put("remoteMtime", it) }
                put("createdAt", conflict.createdAt)
                conflict.localVc?.let { put("localVc", it.toJson()) }
                conflict.remoteVc?.let { put("remoteVc", it.toJson()) }
                conflict.localState?.let { put("localState", it.raw) }
                conflict.remoteState?.let { put("remoteState", it.raw) }
                conflict.conflictType?.let { put("conflictType", it.raw) }
                if (conflict.resolved) put("resolved", true)
                conflict.resolution?.let { put("resolution", it.raw) }
                conflict.resolvedAt?.let { put("resolvedAt", it) }
            })
        }
        writeAtomic(conflictsFile, array.toString())
    }

    private fun conflictKey(conflict: SyncConflictRecord): String =
        listOf(
            conflict.path,
            conflict.conflictPath,
            conflict.kind,
            conflict.localHash,
            conflict.remoteHash,
            conflict.localVc?.key(),
            conflict.remoteVc?.key(),
        ).joinToString("|")

    private fun writeAtomic(target: File, content: String) {
        val temporary = File(target.parentFile, ".${target.name}.tmp")
        temporary.writeText(content, Charsets.UTF_8)
        if (!temporary.renameTo(target)) {
            target.writeText(content, Charsets.UTF_8)
            temporary.delete()
        }
    }
}
