package com.flareins.app.data

import com.flareins.engine.Engine
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Base64
import java.util.Date
import java.util.Locale

/**
 * Conflict copies live under `.flareins/conflicts/` as `<same-name>.json`.
 *
 * The whole `.flareins/` tree is excluded from sync, search and file listing, so
 * conflict bytes never loop back to the peer and never appear as user notes.
 */
object ConflictCopyStore {
    private const val TYPE = "flareins-conflict"
    private const val CONFLICT_ROOT = ".flareins/conflicts"

    data class Payload(
        val sourcePath: String,
        val content: ByteArray,
        val encoding: String,
        val createdAt: Long,
        val side: String,
        val kind: String,
        val localHash: String?,
        val remoteHash: String?,
    ) {
        val text: String get() = String(content, Charsets.UTF_8)
    }

    /** Hidden conflict directory path with the source's folder structure preserved. */
    fun pathFor(
        sourcePath: String,
        exists: (String) -> Boolean,
        createdAt: Long = System.currentTimeMillis(),
    ): String {
        val dot = sourcePath.lastIndexOf('.')
        val stem = if (dot > 0) sourcePath.substring(0, dot) else sourcePath
        val slash = stem.lastIndexOf('/')
        val directory = if (slash >= 0) stem.substring(0, slash + 1) else ""
        val name = if (slash >= 0) stem.substring(slash + 1) else stem
        val base = "$CONFLICT_ROOT/$directory$name-conflict-${stamp(createdAt)}"
        var candidate = "$base.json"
        var suffix = 2
        while (exists(candidate)) {
            candidate = "$base-$suffix.json"
            suffix++
        }
        return candidate
    }

    private fun stamp(time: Long): String =
        SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date(time))

    fun isConflictJson(relative: String, read: (String) -> String?): Boolean {
        if (!relative.endsWith(".json", ignoreCase = true)) return false
        return runCatching {
            JSONObject(read(relative).orEmpty()).optString("type") == TYPE
        }.getOrDefault(false)
    }

    fun write(
        engine: Engine,
        sourcePath: String,
        targetPath: String,
        content: ByteArray,
        encoding: String = "utf8",
        createdAt: Long = System.currentTimeMillis(),
        side: String = "local",
        kind: String = "conflict",
        localHash: String? = null,
        remoteHash: String? = null,
    ) {
        val json = JSONObject()
            .put("type", TYPE)
            .put("sourcePath", sourcePath)
            .put("createdAt", createdAt)
            .put("side", side)
            .put("kind", kind)
            .put("encoding", encoding)
            .put("content", if (encoding == "base64") {
                Base64.getEncoder().encodeToString(content)
            } else {
                String(content, Charsets.UTF_8)
            })
        localHash?.let { json.put("localHash", it) }
        remoteHash?.let { json.put("remoteHash", it) }
        engine.vault.write(json.toString(), targetPath)
    }

    fun read(engine: Engine, path: String): Payload? {
        if (!path.endsWith(".json", ignoreCase = true)) return null
        return runCatching {
            val json = JSONObject(engine.vault.read(path))
            if (json.optString("type") != TYPE) return null
            val source = json.optString("sourcePath").takeIf { it.isNotEmpty() } ?: return null
            val encoding = json.optString("encoding").ifBlank { "utf8" }
            val raw = json.optString("content")
            val bytes = if (encoding == "base64") Base64.getDecoder().decode(raw) else raw.toByteArray(Charsets.UTF_8)
            Payload(
                sourcePath = source,
                content = bytes,
                encoding = encoding,
                createdAt = json.optLong("createdAt", System.currentTimeMillis()),
                side = json.optString("side").ifBlank { "local" },
                kind = json.optString("kind").ifBlank { "conflict" },
                localHash = json.optString("localHash").takeIf { it.isNotEmpty() },
                remoteHash = json.optString("remoteHash").takeIf { it.isNotEmpty() },
            )
        }.getOrNull()
    }

}
