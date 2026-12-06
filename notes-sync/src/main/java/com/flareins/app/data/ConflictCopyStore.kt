package com.flareins.app.data

import com.flareins.app.lan.LanSyncState
import com.flareins.engine.Engine
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Base64
import java.util.Date
import java.util.Locale

/**
 * Conflict copies live beside their source note as <same-name>.json.
 *
 * They are deliberately not Markdown: notes, search and the LAN manifest all
 * ignore them, while the recovery UI can still read the preserved content.
 */
object ConflictCopyStore {
    private const val TYPE = "flareins-conflict"
    private val MOBILE_COPY = Regex("""-conflict-mobile-(\d{8}-\d{6})(?:-\d+)?(?=\.[^./]+$)""")
    private val DESKTOP_COPY = Regex("""-conflict-[A-Za-z0-9_-]+-(\d{8}T\d{6})(?:\d+)?Z?(?:-\d+)?(?=\.[^./]+$)""")
    private val LEGACY_PREFIX = Regex("""^\d+-(?:local|remote)-""")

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

    data class Migration(val converted: Int, val failed: Int)

    /** Same directory as the source, original name + conflict timestamp, `.json` extension. */
    fun pathFor(
        sourcePath: String,
        exists: (String) -> Boolean,
        createdAt: Long = System.currentTimeMillis(),
    ): String {
        val dot = sourcePath.lastIndexOf('.')
        val stem = if (dot > 0) sourcePath.substring(0, dot) else sourcePath
        val base = "$stem-conflict-${stamp(createdAt)}"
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

    /**
     * Converts legacy `-conflict-mobile-*` / `-conflict-<device>-*` Markdown
     * copies into the new JSON form and removes the originals from the vault.
     */
    fun migrateLegacy(engine: Engine, syncState: LanSyncState): Migration {
        val markdown = engine.vault.listMarkdownFiles()
        var converted = 0
        var failed = 0
        for (path in markdown) {
            val source = legacySource(path, markdown) ?: continue
            runCatching {
                val createdAt = runCatching {
                    engine.vault.resolver.resolve(path).lastModified()
                }.getOrDefault(System.currentTimeMillis())
                val side = if (path.contains("-remote-")) "remote" else "local"
                val legacyStamp = MOBILE_COPY.find(path)?.groupValues?.get(1)
                    ?: DESKTOP_COPY.find(path)?.groupValues?.get(1)
                val conflictAt = legacyStamp?.let { value ->
                    val pattern = if (value.contains('T')) "yyyyMMdd'T'HHmmss" else "yyyyMMdd-HHmmss"
                    runCatching { SimpleDateFormat(pattern, Locale.US).parse(value)?.time }.getOrNull()
                } ?: createdAt
                val target = pathFor(source, { candidate ->
                    engine.vault.exists(candidate) || candidate in markdown
                }, conflictAt)
                write(
                    engine = engine,
                    sourcePath = source,
                    targetPath = target,
                    content = engine.vault.read(path).toByteArray(Charsets.UTF_8),
                    encoding = "utf8",
                    createdAt = createdAt,
                    side = side,
                    kind = "migrated",
                )
                syncState.replaceConflictPath(path, target)
                engine.vault.remove(path)
                converted++
            }.getOrElse {
                failed++
            }
        }
        if (converted > 0) engine.reconcile()
        return Migration(converted, failed)
    }

    private fun legacySource(path: String, all: List<String>): String? {
        val slash = path.lastIndexOf('/')
        val directory = if (slash >= 0) path.substring(0, slash + 1) else ""
        val name = path.substringAfterLast('/')
        val dot = name.lastIndexOf('.')
        val stem = if (dot > 0) name.substring(0, dot) else name
        val extension = if (dot > 0) name.substring(dot) else ""
        for (pattern in listOf(MOBILE_COPY, DESKTOP_COPY)) {
            val cleaned = pattern.replace(stem, "")
            if (cleaned != stem) return "$directory$cleaned$extension"
        }
        if (path.contains("/conflicts/") && LEGACY_PREFIX.containsMatchIn(stem)) {
            val cleaned = LEGACY_PREFIX.replace(stem, "")
            all.firstOrNull { it.substringAfterLast('/') == "$cleaned$extension" }?.let { return it }
            return "$directory$cleaned$extension"
        }
        return null
    }

    fun listCopies(engine: Engine): List<File> = engine.vault.root
        .walkTopDown()
        .onEnter { it == engine.vault.root || !it.name.startsWith(".") }
        .filter { it.isFile && it.extension.equals("json", ignoreCase = true) }
        .filter { file ->
            runCatching {
                JSONObject(file.readText(Charsets.UTF_8)).optString("type") == TYPE
            }.getOrDefault(false)
        }
        .toList()
}
