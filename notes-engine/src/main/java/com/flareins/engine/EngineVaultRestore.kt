package com.flareins.engine

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

/** Whole-vault and recovery replacement operations with rollback. */
internal class EngineVaultRestore(private val engine: Engine) {
    private val vault get() = engine.vault

    fun replaceVaultContents(sourceRoot: File) {
        if (!vault.isLocal) {
            throw EngineError(EngineError.Code.IO_FAILED, "whole-vault restore requires local storage")
        }
        if (!sourceRoot.isDirectory) throw EngineError(EngineError.Code.IO_FAILED, "backup is not a directory")
        engine.withEngineLock {
            val source = sourceRoot.canonicalFile
            val current = vault.root.canonicalFile
            if (source == current || source.startsWith(current) || current.startsWith(source)) {
                throw EngineError(EngineError.Code.IO_FAILED, "backup source overlaps the vault")
            }
            val parent = current.parentFile
                ?: throw EngineError(EngineError.Code.IO_FAILED, "vault has no parent directory")
            val previous = File(parent, ".vault-before-restore-${UUID.randomUUID()}")
            if (current.exists()) moveDirectory(current, previous)
            try {
                vault.root.mkdirs()
                source.walkTopDown().filter { it.isFile }.forEach { file ->
                    val relative = file.toRelativeString(source).replace(File.separatorChar, '/')
                    val target = vault.resolver.resolve(relative)
                    target.parentFile?.mkdirs()
                    Files.copy(file.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
                }
                engine.rebuild(Scope.FULL)
                previous.deleteRecursively()
            } catch (error: Exception) {
                vault.root.deleteRecursively()
                vault.root.mkdirs()
                if (previous.exists()) moveDirectory(previous, vault.root)
                engine.rebuild(Scope.FULL)
                throw EngineError(
                    EngineError.Code.IO_FAILED,
                    "vault restore failed: ${error.message ?: error.javaClass.simpleName}",
                )
            }
        }
    }

    fun restoreFilesFrom(sourceRoot: File) {
        if (!sourceRoot.isDirectory) throw EngineError(EngineError.Code.IO_FAILED, "recovery source is not a directory")
        engine.withEngineLock {
            sourceRoot.walkTopDown().filter { it.isFile }.forEach { file ->
                val relative = file.toRelativeString(sourceRoot).replace(File.separatorChar, '/')
                file.inputStream().use { input -> vault.writeBytes(input, relative) }
            }
            engine.rebuild(Scope.FULL)
        }
    }

    fun restoreRecovery(path: String, revisionId: String): String = engine.withEngineLock {
        val content = engine.recoveryStore.read(path, revisionId)
        engine.writePageUnlockedInternal(path, content)
        content
    }

    private fun moveDirectory(source: File, target: File) {
        try {
            Files.move(
                source.toPath(),
                target.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE,
            )
        } catch (_: Exception) {
            if (target.exists()) target.deleteRecursively()
            if (!source.renameTo(target)) {
                throw EngineError(EngineError.Code.IO_FAILED, "cannot move vault for restore")
            }
        }
    }
}
