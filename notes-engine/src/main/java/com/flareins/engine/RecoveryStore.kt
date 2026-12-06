package com.flareins.engine

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.Date
import java.util.UUID
import org.json.JSONObject

/**
 * Bounded page snapshots for short-term recovery.
 *
 * This is intentionally not a version-control system: it keeps recent
 * pre-write snapshots, deduplicates unchanged content and expires old entries.
 */
class RecoveryStore(
    private val vaultRoot: File,
    private val retentionMillis: Long = DEFAULT_RETENTION_MILLIS,
    private val maxPerPage: Int = DEFAULT_MAX_PER_PAGE,
    private val deviceName: String? = null,
) {
    private val root = File(vaultRoot, ".flareins/recovery")
    /** Actual on-disk directory holding this store's snapshots. */
    val directory: File get() = root
    private var lastPurgeMs = 0L

    fun snapshot(path: String, content: String, now: Date = Date()) {
        if (content.isBlank()) return
        // A full tree walk per write is O(N^2) for a batch of edits.
        if (now.time - lastPurgeMs >= 60_000L) {
            purgeExpired(now)
            lastPurgeMs = now.time
        }
        val directory = directory(path)
        directory.mkdirs()
        val files = snapshotFiles(directory)
        val latest = files.maxByOrNull { it.name }
        if (latest != null && runCatching { latest.readText() }.getOrNull() == content) return

        val id = "${now.time}_${UUID.randomUUID().toString().replace("-", "").take(8)}"
        val target = File(directory, "$id.md")
        val temporary = File(directory, ".${UUID.randomUUID()}.tmp")
        try {
            temporary.writeText(content, Charsets.UTF_8)
            moveAtomic(temporary, target)
            writeMetadata(directory, id, deviceName, null)
            File(directory, PATH_FILE).writeText(path, Charsets.UTF_8)
        } catch (error: Exception) {
            temporary.delete()
            throw EngineError(
                EngineError.Code.IO_FAILED,
                "$path recovery snapshot: ${error.message ?: error.javaClass.simpleName}",
            )
        }
        trim(directory)
    }

    fun list(path: String, limit: Int = maxPerPage): List<RecoveryVersion> =
        snapshotFiles(directory(path))
            .sortedByDescending { it.name }
            .take(limit.coerceIn(1, maxPerPage))
            .map { toVersion(it, path) }

    /** Pages that have at least one bounded snapshot, for optional cross-device history sync. */
    fun allPaths(): List<String> = if (!root.isDirectory) {
        emptyList()
    } else {
        root.listFiles().orEmpty()
            .filter { it.isDirectory }
            .mapNotNull { runCatching { File(it, PATH_FILE).readText(Charsets.UTF_8).takeIf(String::isNotBlank) }.getOrNull() }
            .distinct()
            .sorted()
    }

    /** Lets snapshots written before path metadata existed join history sync. */
    fun backfillPaths(paths: Collection<String>) {
        paths.forEach { path ->
            runCatching {
                val dir = directory(path)
                if (dir.isDirectory && !File(dir, PATH_FILE).isFile) {
                    File(dir, PATH_FILE).writeText(path, Charsets.UTF_8)
                }
            }
        }
    }

    /** Imports a snapshot received from another device without touching the note itself. */
    fun import(
        path: String,
        content: String,
        createdAt: Long,
        remoteDevice: String?,
        sourceId: String?,
    ): RecoveryVersion {
        if (content.isBlank()) throw EngineError(EngineError.Code.INVALID_QUERY, "empty recovery snapshot")
        purgeExpired()
        val directory = directory(path)
        directory.mkdirs()
        val hash = sha256(content)
        snapshotFiles(directory).firstOrNull { sha256(it) == hash }?.let { return toVersion(it, path) }

        val id = "${createdAt.coerceAtLeast(0)}_${UUID.randomUUID().toString().replace("-", "").take(8)}"
        val target = File(directory, "$id.md")
        val temporary = File(directory, ".${UUID.randomUUID()}.tmp")
        try {
            temporary.writeText(content, Charsets.UTF_8)
            moveAtomic(temporary, target)
            writeMetadata(directory, id, remoteDevice, sourceId)
            File(directory, PATH_FILE).writeText(path, Charsets.UTF_8)
        } catch (error: Exception) {
            temporary.delete()
            throw EngineError(
                EngineError.Code.IO_FAILED,
                "$path imported recovery snapshot: ${error.message ?: error.javaClass.simpleName}",
            )
        }
        trim(directory)
        return toVersion(target, path)
    }

    fun read(path: String, id: String): String {
        if (!ID_PATTERN.matches(id)) throw EngineError(EngineError.Code.INVALID_QUERY, "invalid recovery id")
        val file = File(directory(path), "$id.md")
        if (!file.isFile) throw EngineError(EngineError.Code.NOTE_NOT_FOUND, "$path@$id")
        return file.readText(Charsets.UTF_8)
    }

    fun movePath(from: String, to: String) {
        val source = directory(from)
        val target = directory(to)
        if (!source.isDirectory || source == target) return
        target.mkdirs()
        source.listFiles()?.filter { it.isFile }?.forEach { file ->
            var destination = File(target, file.name)
            if (destination.exists() && file.name != PATH_FILE) {
                val extension = file.extension.takeIf { it.isNotEmpty() }?.let { ".$it" }.orEmpty()
                destination = File(
                    target,
                    "${System.currentTimeMillis()}_${UUID.randomUUID().toString().replace("-", "").take(8)}$extension",
                )
            }
            moveAtomic(file, destination)
        }
        File(target, PATH_FILE).writeText(to, Charsets.UTF_8)
        source.delete()
        trim(target)
    }

    fun purgeExpired(now: Date = Date()) {
        if (!root.isDirectory) return
        val cutoff = now.time - retentionMillis
        root.walkBottomUp().forEach { entry ->
            if (entry.isFile && entry.extension == "md" && entry.lastModified() < cutoff) {
                entry.delete()
            } else if (entry.isFile && entry.extension == "json" && ID_PATTERN.matches(entry.nameWithoutExtension)) {
                val snapshot = File(entry.parentFile, "${entry.nameWithoutExtension}.md")
                if (!snapshot.isFile) entry.delete()
            } else if (entry.isDirectory && entry != root && entry.listFiles()?.isEmpty() == true) {
                entry.delete()
            }
        }
    }

    private fun toVersion(file: File, path: String): RecoveryVersion {
        val id = file.name.removeSuffix(".md")
        val metadata = readMetadata(file.parentFile, id)
        return RecoveryVersion(
            id = id,
            path = path,
            createdAt = id.substringBefore('_').toLongOrNull() ?: file.lastModified(),
            size = file.length(),
            sha256 = sha256(file),
            device = metadata.first,
            sourceId = metadata.second,
        )
    }

    private fun writeMetadata(directory: File, id: String, device: String?, sourceId: String?) {
        val metadata = JSONObject()
        device?.let { metadata.put("device", it) }
        sourceId?.let { metadata.put("sourceId", it) }
        File(directory, "$id.json").writeText(metadata.toString(), Charsets.UTF_8)
    }

    private fun readMetadata(directory: File?, id: String): Pair<String?, String?> {
        if (directory == null) return null to null
        val json = runCatching { JSONObject(File(directory, "$id.json").readText(Charsets.UTF_8)) }.getOrNull()
            ?: return null to null
        return json.optString("device").takeIf(String::isNotBlank) to
            json.optString("sourceId").takeIf(String::isNotBlank)
    }

    private fun trim(directory: File) {
        snapshotFiles(directory).sortedByDescending { it.name }.drop(maxPerPage).forEach { it.delete() }
    }

    private fun snapshotFiles(directory: File): List<File> =
        directory.listFiles()?.filter { it.isFile && ID_PATTERN.matches(it.name.removeSuffix(".md")) }.orEmpty()

    private fun directory(path: String): File = File(root, sha256(path))

    private fun sha256(value: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(value.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(16 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                if (read > 0) digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun moveAtomic(source: File, target: File) {
        try {
            Files.move(
                source.toPath(),
                target.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE,
            )
        } catch (_: Exception) {
            if (target.exists()) target.delete()
            if (!source.renameTo(target)) throw EngineError(EngineError.Code.IO_FAILED, "cannot move recovery snapshot")
        }
    }

    companion object {
        val DEFAULT_RETENTION_MILLIS = 7L * 24 * 60 * 60 * 1000
        const val DEFAULT_MAX_PER_PAGE = 20
        private const val PATH_FILE = "path.txt"
        private val ID_PATTERN = Regex("""\d+_[a-f0-9]{8}""")
    }
}
