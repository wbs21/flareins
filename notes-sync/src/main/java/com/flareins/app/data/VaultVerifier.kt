package com.flareins.app.data

import com.flareins.app.lan.FileMeta
import com.flareins.engine.Engine
import java.security.MessageDigest

data class VaultIssue(val path: String, val kind: String, val detail: String? = null)

/**
 * Full-vault SHA-256 scan. Tombstone GC is only safe when the vault matches
 * the causal metadata; any discrepancy aborts the collection.
 */
class VaultVerifier(private val engineProvider: () -> Engine) {
    private val engine: Engine get() = engineProvider()

    fun verify(metas: Map<String, FileMeta>): List<VaultIssue> {
        val issues = mutableListOf<VaultIssue>()
        val disk = (
            engine.vault.listMarkdownFiles() +
                engine.assets().map { it.path }
            ).distinct().toSet()
        val tombstones = metas.filterValues { it.isTombstone }

        tombstones.keys.forEach { path ->
            if (path in disk) {
                issues += VaultIssue(path, "resurrected", "A tombstoned file exists on disk")
            }
        }
        metas.filterValues { !it.isTombstone }.keys.forEach { path ->
            if (path !in disk) issues += VaultIssue(path, "missing", "Tracked file is absent")
        }
        disk.forEach { path ->
            val meta = metas[path]
            val bytes = runCatching { engine.vault.readBytes(path) }.getOrNull()
                ?: run {
                    issues += VaultIssue(path, "unresolvable")
                    return@forEach
                }
            if (meta == null) {
                issues += VaultIssue(path, "untracked", "File has no causal metadata")
                return@forEach
            }
            if (meta.isTombstone) return@forEach
            if (sha256(bytes) != meta.hash || bytes.size.toLong() != meta.size) {
                issues += VaultIssue(path, "content-mismatch", "Hash or size differs from metadata")
            }
        }
        return issues
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
