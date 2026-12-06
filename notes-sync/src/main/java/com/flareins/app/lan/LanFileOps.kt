package com.flareins.app.lan

import android.content.Context
import com.flareins.engine.Engine
import java.io.File
import java.net.URLConnection
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.DigestInputStream
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/** File-system side of LAN sync: manifests, verified copies, hashes and conflict names. */
class LanFileOps(
    context: Context,
    private val engineProvider: () -> Engine,
    private val syncAttachments: () -> Boolean,
) {
    data class Entry(
        val path: String,
        val hash: String,
        val mtime: Long,
        val binary: Boolean,
    )

    private val appContext = context.applicationContext
    private val engine: Engine get() = engineProvider()

    fun manifest(root: File): Map<String, Entry> {
        val result = mutableMapOf<String, Entry>()
        if (!root.exists()) return result
        root.walkTopDown()
            .onEnter { it == root || !it.name.startsWith(".") }
            .filter { file ->
                if (!file.isFile || file.name.startsWith(".")) return@filter false
                val relative = file.toRelativeString(root).replace(File.separatorChar, '/')
                relative.endsWith(".md") ||
                    (syncAttachments() && relative.startsWith("attachments/") &&
                        !com.flareins.app.data.ConflictCopyStore.isConflictJson(relative) {
                            runCatching { engine.vault.read(it) }.getOrNull()
                        })
            }
            .forEach { file ->
                val relative = file.toRelativeString(root).replace(File.separatorChar, '/')
                try {
                    engine.vault.resolver.rejectSymlinks(relative)
                } catch (_: Exception) {
                    return@forEach
                }
                result[relative] = Entry(
                    path = relative,
                    hash = sha256Hex(file),
                    mtime = file.lastModified(),
                    binary = !relative.endsWith(".md"),
                )
            }
        return result
    }

    fun snapshot(paths: List<String>) {
        if (paths.isEmpty()) return
        val directory = File(engine.vault.root, ".flareins/sync-snapshots/${stamp()}")
        try {
            if (!directory.mkdirs() && !directory.isDirectory) {
                throw IllegalStateException("cannot create sync safety snapshot")
            }
            paths.forEach { path ->
                val source = engine.vault.resolver.resolve(path)
                if (source.isFile) copyVerified(source, File(directory, path))
            }
        } catch (error: Exception) {
            directory.deleteRecursively()
            throw IllegalStateException(
                "Sync safety snapshot failed: ${error.message ?: error.javaClass.simpleName}",
                error,
            )
        }
        val root = directory.parentFile ?: return
        root.listFiles()?.filter { it.isDirectory }
            ?.sortedByDescending { it.name }
            ?.drop(MAX_SYNC_SNAPSHOTS)
            ?.forEach { it.deleteRecursively() }
    }

    fun conflictPath(path: String, createdAt: Long = System.currentTimeMillis()): String =
        com.flareins.app.data.ConflictCopyStore.pathFor(path, engine.vault::exists, createdAt)

    fun mimeType(path: String): String =
        URLConnection.guessContentTypeFromName(path) ?: "application/octet-stream"

    fun cacheAttachment(path: String, name: String, hash: String?) {
        val source = engine.vault.resolver.resolve(path)
        val cacheDir = File(appContext.filesDir, "AttachmentCache").apply { mkdirs() }
        val prefix = hash?.take(16) ?: "attachment"
        source.copyTo(File(cacheDir, "$prefix-$name"), overwrite = true)
    }

    fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    fun sha256Hex(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        DigestInputStream(file.inputStream(), digest).use { input ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                if (read == 0) continue
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    fun copyVerified(source: File, destination: File) {
        destination.parentFile?.mkdirs()
        val temporary = File(destination.parentFile, ".${destination.name}-${UUID.randomUUID()}.tmp")
        try {
            source.inputStream().use { input ->
                temporary.outputStream().use { output -> input.copyTo(output) }
            }
            if (source.length() != temporary.length() || sha256Hex(source) != sha256Hex(temporary)) {
                throw IllegalStateException("copy verification failed: ${destination.name}")
            }
            try {
                Files.move(
                    temporary.toPath(),
                    destination.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE,
                )
            } catch (_: Exception) {
                Files.move(
                    temporary.toPath(),
                    destination.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                )
            }
        } finally {
            temporary.delete()
        }
    }

    fun stamp(): String =
        SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())

    private companion object {
        const val MAX_SYNC_SNAPSHOTS = 10
    }
}
