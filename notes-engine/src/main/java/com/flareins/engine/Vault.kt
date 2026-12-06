package com.flareins.engine

import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.time.Instant
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID

data class VaultConfig(
    /** Relative path template for daily journal pages. `{date}` is `yyyy-MM-dd` in local time. */
    val journalPathTemplate: String = "journals/{date}.md",
    val pagesDirectory: String = "pages",
    val archiveDirectory: String = "Archive",
) {
    companion object {
        val DEFAULT = VaultConfig()
    }
}

/** Filesystem owner: `.md` files are the single source of truth. All writes are atomic. */
class Vault(val root: File, val config: VaultConfig = VaultConfig.DEFAULT) {
    val resolver = PathResolver(root)

    init {
        root.mkdirs()
    }

    fun journalPath(forDate: Date = Date()): String =
        config.journalPathTemplate.replace("{date}", format(forDate, "yyyy-MM-dd"))

    fun archivePath(forDate: Date = Date()): String =
        "${config.archiveDirectory}/${format(forDate, "yyyy-MM")}.md"

    fun pagePath(named: String): String {
        val clean = if (named.endsWith(".md")) named else "$named.md"
        return if (clean.contains("/")) clean else "${config.pagesDirectory}/$clean"
    }

    fun exists(relative: String): Boolean = try {
        resolver.resolve(relative).exists()
    } catch (_: Exception) {
        false
    }

    fun read(relative: String): String {
        val file = resolver.resolve(relative)
        resolver.rejectSymlinks(relative)
        return try {
            val bytes = file.readBytes()
            String(bytes, Charsets.UTF_8)
        } catch (e: EngineError) {
            throw e
        } catch (e: Exception) {
            throw EngineError(EngineError.Code.IO_FAILED, "$relative: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    fun signature(relative: String): FileSignature? {
        val file = resolver.resolve(relative)
        if (!file.exists()) return null
        return FileSignature(file.lastModified(), file.length())
    }

    fun listMarkdownFiles(): List<String> {
        if (!root.exists()) throw EngineError(EngineError.Code.IO_FAILED, "cannot enumerate vault")
        return root.walkTopDown()
            .onEnter { it == root || !it.name.startsWith(".") }
            .filter { it.isFile && it.name.endsWith(".md") && !it.name.startsWith(".") }
            .mapNotNull { file ->
                val relative = file.toRelativeString(root).replace(File.separatorChar, '/')
                try {
                    resolver.resolve(relative)
                    resolver.rejectSymlinks(relative)
                    relative
                } catch (_: EngineError) {
                    null
                }
            }
            .sorted()
            .toList()
    }

    /** Atomic write: temp file + replace. Never touches the index. */
    fun write(text: String, to: String) {
        val target = resolver.resolve(to)
        resolver.rejectSymlinks(to)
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
            throw EngineError(EngineError.Code.IO_FAILED, "$to: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    /** Atomic binary write used when importing attachments into the vault. */
    fun writeBytes(input: InputStream, to: String) {
        val target = resolver.resolve(to)
        resolver.rejectSymlinks(to)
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
            throw EngineError(EngineError.Code.IO_FAILED, "$to: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    fun remove(relative: String) {
        val file = resolver.resolve(relative)
        resolver.rejectSymlinks(relative)
        if (!file.delete() && file.exists()) {
            throw EngineError(EngineError.Code.IO_FAILED, "$relative: delete failed")
        }
    }

    fun export(to: File): ExportManifest {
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
            createdAt = Instant.now().toString(),
            files = records,
        )
        val manifestFile = File(to, ExportManifest.FILE_NAME)
        manifestFile.writeText(manifest.toJson().toString(2), Charsets.UTF_8)
        // Close the loop: parse the written manifest and hash the files again from disk.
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
            // Keep the old target until the replacement is in place; a failed
            // rename must not destroy the previous note.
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

    /** Prevents recursive copies when a caller passes a path inside (or above) the vault. */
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

    private companion object {
        fun format(date: Date, pattern: String): String {
            val formatter = SimpleDateFormat(pattern, Locale.US)
            formatter.timeZone = TimeZone.getDefault()
            return formatter.format(date)
        }
    }
}
