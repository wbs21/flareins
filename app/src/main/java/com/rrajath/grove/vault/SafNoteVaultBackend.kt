package com.rrajath.grove.vault

import android.content.Context
import android.net.Uri
import com.flareins.engine.ExportFileRecord
import com.flareins.engine.ExportManifest
import com.flareins.engine.FileSignature
import com.flareins.engine.VaultBackend
import com.flareins.engine.VaultFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.time.Instant

/**
 * Notes-engine backend for a user-picked SAF folder. The engine stays
 * synchronous; this adapter bridges to [SafFileStore]'s coroutine API on an IO
 * dispatcher so the rest of the engine (and notes sync) never needs Android
 * types.
 */
class SafNoteVaultBackend(
    context: Context,
    treeUri: Uri,
    rootDocId: String? = null,
) : VaultBackend {
    private val store = SafFileStore(
        context = context.applicationContext,
        treeUri = treeUri,
        ignore = IgnorePatterns(""),
        skipAttachShards = false,
        rootDocIdOverride = rootDocId,
    )

    private fun <T> io(block: suspend () -> T): T = runBlocking(Dispatchers.IO) { block() }

    override fun exists(path: String): Boolean = io { store.exists(path) }

    override fun read(path: String): String = io { store.read(path) }

    override fun readBytes(path: String): ByteArray = io {
        store.openInput(path).use { input -> input.readBytes() }
    }

    override fun signature(path: String): FileSignature? = io {
        store.stat(path)?.let { FileSignature(it.lastModified, it.size) }
    }

    override fun listFiles(): List<VaultFile> = io {
        store.list().map { VaultFile(it.name, it.lastModified, it.size) }
    }

    override fun write(path: String, text: String) = io {
        if (!store.exists(path)) store.create(path)
        store.write(path, text)
    }

    override fun writeBytes(path: String, input: InputStream) {
        io {
            if (!store.exists(path)) store.createBinary(path)
            store.openOutput(path).use { output -> input.copyTo(output) }
            Unit
        }
    }

    override fun remove(path: String) = io {
        store.delete(path)
        Unit
    }

    override fun export(to: File): ExportManifest = io {
        if (to.exists() && to.listFiles()?.isNotEmpty() == true) {
            throw IllegalArgumentException("export target is not empty")
        }
        to.mkdirs()
        val records = listFiles().map { entry ->
            val bytes = readBytes(entry.path)
            val destination = File(to, entry.path)
            destination.parentFile?.mkdirs()
            destination.writeBytes(bytes)
            val hash = sha256(bytes)
            if (destination.length() != bytes.size.toLong() || sha256(destination.readBytes()) != hash) {
                throw IllegalStateException("export verification failed: ${entry.path}")
            }
            ExportFileRecord(entry.path, bytes.size.toLong(), hash)
        }
        val manifest = ExportManifest(
            formatVersion = ExportManifest.FORMAT_VERSION,
            createdAt = Instant.now().toString(),
            files = records,
        )
        File(to, ExportManifest.FILE_NAME).writeText(manifest.toJson().toString(2), Charsets.UTF_8)
        manifest.verify(to)
        manifest
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
