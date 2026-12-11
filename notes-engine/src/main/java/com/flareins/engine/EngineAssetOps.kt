package com.flareins.engine

import java.io.InputStream
import java.security.DigestInputStream
import java.security.MessageDigest

/**
 * Attachment metadata operations of [Engine] (record, import, query, remove).
 *
 * Split from `Engine.kt` so vault/index lifecycle stays separate from asset
 * bookkeeping. Every write still goes through [Engine.vaultWrite] and the same
 * index; [Engine] keeps the public API.
 */
internal class EngineAssetOps(private val engine: Engine) {
    private val vault get() = engine.vault
    private val index get() = engine.indexStore

    /** Records attachment metadata without downloading or indexing file bytes (minimal mode). */
    fun recordAsset(asset: AssetRecord, scope: Scope = Scope.FULL) {
        asset.linkedFrom?.let { engine.authorizeRead(it, scope) }
        engine.withEngineLock { index.upsertAsset(asset) }
    }

    /** Copies an attachment into the vault, computes its hash and records its metadata. */
    fun importAsset(
        input: InputStream,
        path: String,
        name: String,
        mime: String? = null,
        linkedFrom: String? = null,
        scope: Scope = Scope.FULL,
    ): AssetRecord {
        engine.authorizeWrite(path, scope)
        linkedFrom?.let { engine.authorizeRead(it, scope) }
        val normalized = vault.normalize(path)

        return engine.vaultWrite {
            val digest = MessageDigest.getInstance("SHA-256")
            input.use { source -> vault.writeBytes(DigestInputStream(source, digest), normalized) }
            val hash = digest.digest().joinToString("") { "%02x".format(it) }
            val asset = AssetRecord(
                path = normalized,
                name = name,
                hash = hash,
                mime = mime,
                size = vault.signature(normalized)?.size ?: 0,
                linkedFrom = linkedFrom,
            )
            try {
                index.upsertAsset(asset)
            } catch (e: Exception) {
                vault.remove(normalized)
                throw e
            }
            engine.noteChangedInternal()
            asset
        }
    }

    fun assets(linkedFrom: String? = null, scope: Scope = Scope.FULL): List<AssetRecord> =
        engine.queryOps.assets(linkedFrom, scope)

    /** True when another note still references [assetPath] via a link or embed. */
    fun assetReferencedElsewhere(
        assetPath: String,
        excluding: String,
        scope: Scope = Scope.FULL,
    ): Boolean = engine.queryOps.assetReferencedElsewhere(assetPath, excluding, scope)

    fun removeAsset(path: String, scope: Scope = Scope.FULL) {
        val normalized = vault.normalize(path)
        engine.authorizeWrite(normalized, scope)
        engine.vaultWrite {
            if (vault.exists(normalized)) vault.remove(normalized)
            index.removeAsset(normalized)
            engine.noteChangedInternal()
        }
    }
}
