package com.flareins.app.data

import android.content.Context
import com.flareins.app.lan.SyncAuditRecord
import com.flareins.app.lan.VectorClock
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/** Bounded, append-only audit trail for sync decisions and conflict resolutions. */
class SyncAuditStore(context: Context) {
    private val file = File(context.filesDir, "lan/audit.json").apply { parentFile?.mkdirs() }
    private val lock = Any()

    fun load(): List<SyncAuditRecord> = synchronized(lock) {
        if (!file.isFile) return emptyList()
        runCatching {
            val array = JSONArray(file.readText())
            (0 until array.length()).mapNotNull { index ->
                val item = array.getJSONObject(index)
                val path = item.optString("path").takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                SyncAuditRecord(
                    id = item.optString("id").ifBlank { UUID.randomUUID().toString() },
                    path = path,
                    op = item.optString("op"),
                    source = item.optString("source"),
                    vc = item.optJSONObject("vc")?.let { VectorClock.from(it) },
                    hash = item.optString("hash").takeIf { it.isNotEmpty() },
                    detail = item.optString("detail").takeIf { it.isNotEmpty() },
                    at = item.optLong("at"),
                )
            }.sortedByDescending { it.at }
        }.getOrDefault(emptyList())
    }

    fun add(record: SyncAuditRecord) = synchronized(lock) {
        val records = (load() + record).sortedByDescending { it.at }.take(MAX_ENTRIES)
        val array = JSONArray()
        records.forEach { item ->
            array.put(JSONObject().apply {
                put("id", item.id)
                put("path", item.path)
                put("op", item.op)
                put("source", item.source)
                item.vc?.let { put("vc", it.toJson()) }
                item.hash?.let { put("hash", it) }
                item.detail?.let { put("detail", it) }
                put("at", item.at)
            })
        }
        val temp = File(file.parentFile, ".${file.name}.tmp")
        temp.writeText(array.toString(), Charsets.UTF_8)
        if (!temp.renameTo(file)) {
            file.writeText(array.toString(), Charsets.UTF_8)
            temp.delete()
        }
    }

    companion object {
        const val MAX_ENTRIES = 2000
    }
}
