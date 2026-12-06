package com.flareins.engine

import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.UUID

/** One file in the vault, independent of whether the bytes live on disk or behind SAF. */
data class VaultFile(
    val path: String,
    val lastModified: Long,
    val size: Long,
)

/**
 * Byte-level vault storage. [Vault] adds the Markdown path rules on top; local
 * vaults use [LocalVaultBackend], Android builds with a user-picked SAF folder
 * provide their own backend.
 */
interface VaultBackend {
    fun exists(path: String): Boolean
    fun read(path: String): String
    fun readBytes(path: String): ByteArray
    fun signature(path: String): FileSignature?

    /** All non-dot files, relative to the vault root, including attachments. */
    fun listFiles(): List<VaultFile>

    fun write(path: String, text: String)
    fun writeBytes(path: String, input: InputStream)
    fun remove(path: String)
    fun export(to: File): ExportManifest
}

/** The original `.md is a file on disk` backend. */
class LocalVaultBackend(
    private val root: File,
    private val resolver: PathResolver,
) : VaultBackend {

    override fun exists(relative: String): Boolean = try {
        resolver.resolve(relative).exists()
    } catch (_: Exception) {
        false
    }

    override fun read(relative: String): String {
        val file = resolver.resolve(relative)
        resolver.rejectSymlinks(relative)
        return try {
            String(file.readBytes(), Charsets.UTF_8)
        } catch (e: EngineError) {
            throw e
        } catch (e: Exception) {
            throw EngineError(EngineError.Code.IO_FAILED, "$relative: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    override fun readBytes(relative: String): ByteArray {
        val file = resolver.resolve(relative)
        resolver.rejectSymlinks(relative)
        return try {
            file.readBytes()
        } catch (e: EngineError) {
            throw e
        } catch (e: Exception) {
            throw EngineError(EngineError.Code.IO_FAILED, "$relative: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    override fun signature(relative: String): FileSignature? {
        val file = resolver.resolve(relative)
        if (!file.exists()) return null
        return FileSignature(file.lastModified(), file.length())
    }

    override fun listFiles(): List<VaultFile> {
        if (!root.exists()) throw EngineError(EngineError.Code.IO_FAILED, "cannot enumerate vault")
        return root.walkTopDown()
            .onEnter { it == root || !it.name.startsWith(".") }
            .filter { it.isFile && !it.name.startsWith(".") }
            .mapNotNull { file ->
                val relative = file.toRelativeString(root).replace(File.separatorChar, '/')
                try {
                    resolver.resolve(relative)
                    resolver.rejectSymlinks(relative)
                    VaultFile(relative, file.lastModified(), file.length())
                } catch (_: EngineError) {
                    null
                }
            }
            .sortedBy { it.path }
            .toList()
    }

    override fun write(path: String, text: String) {
        val target = resolver.resolve(path)
        resolver.rejectSymlinks(path)
        target.parentFile?.mkdirs()
        val temporary = File(target.parentFile, ".flareins-${UUID.randomUUID()}.tmp")
        try {
            temporary.writeBytes(text.toByteArray(Charsets.UTF_8))
            moveAtomic(temporary, target)
        } catch (e: EngineError) {
            temporary.delete()
            throw e
        } catch (e: Exception) {
            temporary.delete()
            throw EngineError(EngineError.Code.IO_FAILED, "$path: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    override fun writeBytes(path: String, input: InputStream) {
        val target = resolver.resolve(path)
        resolver.rejectSymlinks(path)
        target.parentFile?.mkdirs()
        val temporary = File(target.parentFile, ".flareins-${UUID.randomUUID()}.tmp")
        try {
            temporary.outputStream().use { output -> input.copyTo(output) }
            moveAtomic(temporary, target)
        } catch (e: EngineError) {
            temporary.delete()
            throw e
        } catch (e: Exception) {
            temporary.delete()
            throw EngineError(EngineError.Code.IO_FAILED, "$path: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    override fun remove(relative: String) {
        val file = resolver.resolve(relative)
        resolver.rejectSymlinks(relative)
        if (!file.delete() && file.exists()) {
            throw EngineError(EngineError.Code.IO_FAILED, "$relative: delete failed")
        }
    }

    override fun export(to: File): ExportManifest {
        assertOutsideVault(to)
        if (to.exists() && to.listFiles()?.isNotEmpty() == true) {
            throw EngineError(EngineError.Code.IO_FAILED, "export target is not empty")
        }
        to.mkdirs()
        val records = root.walkTopDown()
            .onEnter { it == root || !it.name.startsWith(".") }
            .filter { it.isFile && !it.name.startsWith(".") }
            .map { source ->
                val relative = source.toRelativeString(root).replace(File.separatorChar, '/')
                val destination = File(to, relative)
                destination.parentFile?.mkdirs()
                if (destination.exists()) destination.delete()
                Files.copy(source.toPath(), destination.toPath(), StandardCopyOption.REPLACE_EXISTING)
                val sourceHash = sha256(source)
                val copiedHash = sha256(destination)
                if (source.length() != destination.length() || sourceHash != copiedHash) {
                    throw EngineError(EngineError.Code.IO_FAILED, "export verification failed: $relative")
                }
                ExportFileRecord(relative, destination.length(), copiedHash)
            }
            .sortedBy { it.path }
            .toList()

        val manifest = ExportManifest(
            formatVersion = ExportManifest.FORMAT_VERSION,
            createdAt = java.time.Instant.now().toString(),
            files = records,
        )
        val manifestFile = File(to, ExportManifest.FILE_NAME)
        manifestFile.writeText(manifest.toJson().toString(2), Charsets.UTF_8)
        manifest.verify(to)
        return manifest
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
            val backup = File(target.parentFile, ".${target.name}.${UUID.randomUUID()}.bak")
            if (target.exists() && !target.renameTo(backup)) {
                throw EngineError(EngineError.Code.IO_FAILED, "cannot replace ${target.name}")
            }
            if (!source.renameTo(target)) {
                runCatching { if (backup.exists()) backup.renameTo(target) }
                throw EngineError(EngineError.Code.IO_FAILED, "cannot move ${source.name}")
            }
            backup.delete()
        }
    }

    private fun assertOutsideVault(target: File) {
        val rootPath = root.canonicalFile.path
        val targetPath = target.canonicalFile.path
        val rootPrefix = rootPath.let { if (it.endsWith(File.separator)) it else "$it${File.separator}" }
        val targetPrefix = targetPath.let { if (it.endsWith(File.separator)) it else "$it${File.separator}" }
        if (rootPath == targetPath || rootPath.startsWith(targetPrefix) || targetPath.startsWith(rootPrefix)) {
            throw EngineError(EngineError.Code.IO_FAILED, "export target overlaps the vault")
        }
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
