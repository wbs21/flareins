package com.flareins.app.lan

import android.content.Context
import com.flareins.app.data.ConflictCopyStore
import com.flareins.app.data.SyncStateDirs
import com.flareins.engine.Engine
import com.flareins.engine.VaultPathPolicy
import java.io.File
import java.net.URLConnection
import java.security.DigestInputStream
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Vault access for LAN sync: manifests, safety copies, hashes and conflict names. */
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

    fun stateRoot(): File = SyncStateDirs.root(engine, appContext.filesDir)

    fun manifest(): Map<String, Entry> {
        val result = mutableMapOf<String, Entry>()
        val includeBinary = syncAttachments()
        for (file in engine.vault.listFiles()) {
            val relative = file.path
            if (!VaultPathPolicy.isSyncable(relative)) continue
            val isText = VaultPathPolicy.isText(relative)
            if (!isText && !includeBinary) continue
            if (ConflictCopyStore.isConflictJson(relative) {
                    runCatching { engine.vault.read(it) }.getOrNull()
                }
            ) {
                continue
            }
            val bytes = runCatching { engine.vault.readBytes(relative) }.getOrNull() ?: continue
            result[relative] = Entry(
                path = relative,
                hash = sha256Hex(bytes),
                mtime = file.lastModified,
                binary = !isText,
            )
        }
        return result
    }

    fun snapshot(paths: List<String>) {
        if (paths.isEmpty()) return
        val directory = File(stateRoot(), "sync-snapshots/${stamp()}")
        try {
            if (!directory.mkdirs() && !directory.isDirectory) {
                throw IllegalStateException("cannot create sync safety snapshot")
            }
            paths.forEach { path ->
                val bytes = runCatching { engine.vault.readBytes(path) }.getOrNull() ?: return@forEach
                val destination = File(directory, path)
                destination.parentFile?.mkdirs()
                destination.writeBytes(bytes)
                if (sha256Hex(bytes) != sha256Hex(destination)) {
                    throw IllegalStateException("snapshot verification failed: $path")
                }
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

    /** Copies a note/attachment into the sync trash before a remote delete removes it. */
    fun trash(path: String): Boolean {
        val bytes = runCatching { engine.vault.readBytes(path) }.getOrNull() ?: return false
        val directory = File(stateRoot(), "sync-trash/${stamp()}")
        val destination = File(directory, path)
        return runCatching {
            destination.parentFile?.mkdirs()
            destination.writeBytes(bytes)
            sha256Hex(bytes) == sha256Hex(destination)
        }.getOrDefault(false)
    }

    fun conflictPath(path: String, createdAt: Long = System.currentTimeMillis()): String =
        ConflictCopyStore.pathFor(path, engine.vault::exists, createdAt)

    fun mimeType(path: String): String =
        URLConnection.guessContentTypeFromName(path) ?: "application/octet-stream"

    fun cacheAttachment(path: String, name: String, hash: String?) {
        val bytes = engine.vault.readBytes(path)
        val cacheDir = File(appContext.filesDir, "AttachmentCache").apply { mkdirs() }
        val prefix = hash?.take(16) ?: "attachment"
        File(cacheDir, "$prefix-$name").writeBytes(bytes)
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


    fun stamp(): String =
        SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())

    private companion object {
        const val MAX_SYNC_SNAPSHOTS = 10
    }
}
