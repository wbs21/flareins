package com.flareins.engine

import java.io.File

/**
 * Local snapshot/recovery operations of [Engine].
 *
 * Kept separate from note writes because they are driven by settings and LAN
 * sync rather than the editor: read/import snapshots, restore a note, and
 * replace or merge the whole vault from a backup. All entry points preserve the
 * `vault gate -> engine index lock` order through [Engine.vaultWrite].
 */
internal class EngineRecoveryOps(private val engine: Engine) {
    private val vault get() = engine.vault
    private val recovery get() = engine.recoveryStore

    fun recoveryVersions(
        path: String,
        limit: Int = RecoveryStore.DEFAULT_MAX_PER_PAGE,
        scope: Scope = Scope.FULL,
    ): List<RecoveryVersion> {
        engine.authorizeRead(path, scope)
        val normalized = vault.normalize(path)
        return engine.withEngineLock { recovery.list(normalized, limit) }
    }

    /** Paths with local snapshots that can be offered to another device. */
    fun recoverablePaths(): List<String> = engine.withEngineLock { recovery.allPaths() }

    /** Snapshot metadata including hashes and origin devices, for LAN history sync. */
    fun recoveryHistory(
        path: String,
        limit: Int = RecoveryStore.DEFAULT_MAX_PER_PAGE,
        scope: Scope = Scope.FULL,
    ): List<RecoveryVersion> {
        engine.authorizeRead(path, scope)
        return engine.withEngineLock { recovery.list(vault.normalize(path), limit) }
    }

    /** Reads one snapshot without changing the live note or creating another snapshot. */
    fun readRecoveryVersion(path: String, id: String, scope: Scope = Scope.FULL): String {
        engine.authorizeRead(path, scope)
        return engine.withEngineLock { recovery.read(vault.normalize(path), id) }
    }

    /** Stores a snapshot from another device without modifying the live note. */
    fun importRecoveryVersion(
        path: String,
        content: String,
        createdAt: Long,
        remoteDevice: String?,
        sourceId: String?,
        scope: Scope = Scope.FULL,
    ): RecoveryVersion {
        engine.authorizeWrite(path, scope)
        val normalized = vault.normalize(path)
        return engine.withEngineLock { recovery.import(normalized, content, createdAt, remoteDevice, sourceId) }
    }

    /**
     * Replaces vault files with a verified backup. The old vault is moved aside
     * first and restored automatically if staging or indexing fails.
     */
    fun replaceVaultContents(sourceRoot: File) =
        engine.vaultWrite { engine.vaultRestoreOps.replaceVaultContents(sourceRoot) }

    /** Merges files from a recovery directory into the current vault and rebuilds the index. */
    fun restoreFilesFrom(sourceRoot: File) =
        engine.vaultWrite { engine.vaultRestoreOps.restoreFilesFrom(sourceRoot) }

    /** Restores a bounded snapshot; the current page is snapshotted first. */
    fun restoreRecovery(
        path: String,
        revisionId: String,
        scope: Scope = Scope.FULL,
    ): String {
        engine.authorizeRead(path, scope)
        engine.authorizeWrite(path, scope)
        val normalized = vault.normalize(path)
        return engine.vaultWrite { engine.vaultRestoreOps.restoreRecovery(normalized, revisionId) }
    }
}
