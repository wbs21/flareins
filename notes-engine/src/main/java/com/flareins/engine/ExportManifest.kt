package com.flareins.engine

import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import org.json.JSONArray
import org.json.JSONObject

data class ExportFileRecord(
    val path: String,
    val size: Long,
    val sha256: String,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("path", path)
        put("size", size)
        put("sha256", sha256)
    }

    companion object {
        fun fromJson(json: JSONObject): ExportFileRecord = ExportFileRecord(
            path = json.getString("path"),
            size = json.getLong("size"),
            sha256 = json.getString("sha256"),
        )
    }
}

data class ExportManifest(
    val formatVersion: Int,
    val createdAt: String,
    val files: List<ExportFileRecord>,
) {
    val totalBytes: Long get() = files.sumOf { it.size }

    fun toJson(): JSONObject = JSONObject().apply {
        put("formatVersion", formatVersion)
        put("createdAt", createdAt)
        put("totalFiles", files.size)
        put("totalBytes", totalBytes)
        put("files", JSONArray(files.map { it.toJson() }))
    }

    /** Re-reads the manifest and every exported file from disk after a write. */
    fun verify(directory: File) {
        if (formatVersion != FORMAT_VERSION) {
            throw EngineError(EngineError.Code.IO_FAILED, "unsupported export format: $formatVersion")
        }
        val manifestFile = File(directory, FILE_NAME)
        if (!manifestFile.isFile) throw EngineError(EngineError.Code.IO_FAILED, "export manifest is missing")
        val reread = runCatching { fromJson(manifestFile.readText(Charsets.UTF_8)) }
            .getOrElse { throw EngineError(EngineError.Code.IO_FAILED, "export manifest is unreadable") }
        if (reread != this) throw EngineError(EngineError.Code.IO_FAILED, "export manifest changed after write")

        val expected = files.associateBy { it.path }
        val actual = mutableMapOf<String, ExportFileRecord>()
        directory.walkTopDown().forEach { file ->
            if (!file.isFile) return@forEach
            if (Files.isSymbolicLink(file.toPath())) {
                throw EngineError(EngineError.Code.IO_FAILED, "export contains a symbolic link")
            }
            val relative = file.toRelativeString(directory).replace(File.separatorChar, '/')
            if (relative == FILE_NAME) return@forEach
            actual[relative] = ExportFileRecord(relative, file.length(), sha256(file))
        }
        if (actual.keys != expected.keys) {
            throw EngineError(EngineError.Code.IO_FAILED, "export file manifest mismatch")
        }
        expected.forEach { (path, record) ->
            val found = actual[path] ?: throw EngineError(EngineError.Code.IO_FAILED, "export file missing: $path")
            if (found.size != record.size || found.sha256 != record.sha256) {
                throw EngineError(EngineError.Code.IO_FAILED, "export verification failed: $path")
            }
        }
    }

    companion object {
        const val FILE_NAME = "flareins-export-manifest.json"
        const val FORMAT_VERSION = 1

        fun fromJson(text: String): ExportManifest {
            val json = JSONObject(text)
            val version = json.getInt("formatVersion")
            if (version != FORMAT_VERSION) {
                throw EngineError(EngineError.Code.IO_FAILED, "unsupported export format: $version")
            }
            val array = json.getJSONArray("files")
            val files = (0 until array.length()).map { index ->
                ExportFileRecord.fromJson(array.getJSONObject(index))
            }
            if (files.distinctBy { it.path }.size != files.size) {
                throw EngineError(EngineError.Code.IO_FAILED, "export manifest has duplicate paths")
            }
            if (files.any {
                it.path == FILE_NAME || it.path.startsWith("/") || it.path.contains('\\') ||
                    it.path.split('/').any { part -> part == ".." }
            }) {
                throw EngineError(EngineError.Code.IO_FAILED, "export manifest has unsafe path")
            }
            if (json.optLong("totalFiles", files.size.toLong()) != files.size.toLong() ||
                json.optLong("totalBytes", files.sumOf { it.size }) != files.sumOf { it.size }
            ) {
                throw EngineError(EngineError.Code.IO_FAILED, "export manifest totals mismatch")
            }
            return ExportManifest(
                formatVersion = version,
                createdAt = json.getString("createdAt"),
                files = files.sortedBy { it.path },
            )
        }

        private fun sha256(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    if (read > 0) digest.update(buffer, 0, read)
                }
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }
    }
}
