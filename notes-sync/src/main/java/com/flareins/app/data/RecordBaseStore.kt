package com.flareins.app.data

import org.json.JSONObject
import java.io.File

/**
 * Last successfully synced text of each Flare record file. Three-way record
 * merges use it to tell a record deletion from a record that was never seen:
 * a record missing on one side but absent from the baseline only needs to be
 * added, while a baselined record that disappeared was deleted.
 *
 * The store is local sync state and never joins the LAN manifest.
 */
class RecordBaseStore(private val file: File) {
    private val lock = Any()

    init {
        file.parentFile?.mkdirs()
    }

    fun load(path: String): String? = synchronized(lock) {
        if (!file.isFile) return null
        runCatching {
            JSONObject(file.readText(Charsets.UTF_8))
                .optString(path)
                .takeIf { it.isNotEmpty() }
        }.getOrNull()
    }

    fun save(path: String, text: String) = synchronized(lock) {
        val json = read()
        json.put(path, text)
        write(json)
    }

    fun remove(path: String) = synchronized(lock) {
        val json = read()
        if (!json.has(path)) return
        json.remove(path)
        write(json)
    }

    fun clear() = synchronized(lock) {
        if (file.exists()) file.delete()
    }

    /** Snapshot for a sync transaction rollback. */
    fun snapshot(): Map<String, String> = synchronized(lock) {
        val json = read()
        buildMap {
            json.keys().forEach { path ->
                json.optString(path).takeIf { it.isNotEmpty() }?.let { put(path, it) }
            }
        }
    }

    fun restore(snapshot: Map<String, String>) = synchronized(lock) {
        val json = JSONObject()
        snapshot.toSortedMap().forEach { (path, text) -> json.put(path, text) }
        write(json)
    }

    private fun read(): JSONObject =
        if (!file.isFile) JSONObject()
        else runCatching { JSONObject(file.readText(Charsets.UTF_8)) }.getOrDefault(JSONObject())

    private fun write(json: JSONObject) {
        val temp = File(file.parentFile, ".${file.name}.tmp")
        temp.writeText(json.toString(), Charsets.UTF_8)
        if (!temp.renameTo(file)) {
            file.writeText(json.toString(), Charsets.UTF_8)
            temp.delete()
        }
    }
}
