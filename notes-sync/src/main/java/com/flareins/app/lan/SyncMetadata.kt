package com.flareins.app.lan

import org.json.JSONObject

enum class FileState(val raw: String) {
    LIVE("live"),
    DELETED("deleted");

    companion object {
        fun from(raw: String?): FileState = entries.firstOrNull { it.raw == raw } ?: LIVE
    }
}

/**
 * Per-path causal metadata. A tombstone is simply a [DELETED] meta kept in the
 * same table as live files — deletions are events, not the absence of a record.
 */
data class FileMeta(
    val path: String,
    val state: FileState,
    val vc: VectorClock,
    val hash: String,
    val size: Long,
    val updatedBy: String,
    val updatedAt: Long,
    val renamedFrom: String? = null,
) {
    val isTombstone: Boolean get() = state == FileState.DELETED

    fun toJson(): JSONObject = JSONObject().apply {
        put("path", path)
        put("state", state.raw)
        put("vc", vc.toJson())
        put("hash", hash)
        put("size", size)
        put("updatedBy", updatedBy)
        put("updatedAt", updatedAt)
        renamedFrom?.let { put("renamedFrom", it) }
    }

    companion object {
        fun from(json: JSONObject): FileMeta? {
            val path = json.optString("path").takeIf { it.isNotEmpty() } ?: return null
            val vc = VectorClock.from(json.optJSONObject("vc"))
            if (vc.isEmpty()) return null
            return FileMeta(
                path = path,
                state = FileState.from(json.optString("state")),
                vc = vc,
                hash = json.optString("hash"),
                size = json.optLong("size"),
                updatedBy = json.optString("updatedBy"),
                updatedAt = json.optLong("updatedAt"),
                renamedFrom = json.optString("renamedFrom").takeIf { it.isNotEmpty() },
            )
        }
    }
}

data class LocalMetaResult(
    val meta: FileMeta,
    val changed: Boolean,
)

/**
 * Reconciles disk content with the last causally tracked metadata.
 *
 * A changed live file, or a file that reappeared after a tombstone, must advance
 * this device's component before it is compared with a peer. Reusing the old
 * clock turns an ordinary local edit into a same-version conflict.
 */
fun reconcileLocalMeta(
    path: String,
    hash: String,
    size: Long,
    existing: FileMeta?,
    node: String,
    now: Long,
    nextClock: () -> VectorClock,
): LocalMetaResult {
    val changed = existing == null ||
        existing.state != FileState.LIVE ||
        existing.hash != hash ||
        existing.size != size
    val clock = if (changed) nextClock() else existing.vc
    return LocalMetaResult(
        meta = FileMeta(
            path = path,
            state = FileState.LIVE,
            vc = clock,
            hash = hash,
            size = size,
            updatedBy = node,
            updatedAt = now,
            renamedFrom = existing?.renamedFrom,
        ),
        changed = changed,
    )
}

enum class ConflictType(val raw: String) {
    MODIFY_MODIFY("modify-modify"),
    DELETE_MODIFY("delete-modify"),
    MODIFY_DELETE("modify-delete"),
    RENAME_MODIFY("rename-modify"),
    SAME_VERSION("same-version-different-content");

    companion object {
        fun from(raw: String?): ConflictType = entries.firstOrNull { it.raw == raw } ?: MODIFY_MODIFY
    }
}

enum class ConflictChoice(val raw: String) {
    KEEP_LOCAL("keep-local"),
    KEEP_REMOTE("keep-remote"),
    KEEP_BOTH("keep-both");

    companion object {
        fun from(raw: String?): ConflictChoice = entries.firstOrNull { it.raw == raw } ?: KEEP_LOCAL
    }
}

sealed class SyncDecision {
    data object SkipIdentical : SyncDecision()
    data object ApplyLocal : SyncDecision()
    data object ApplyRemote : SyncDecision()
    data class MergeTombstone(val meta: FileMeta) : SyncDecision()
    data class Conflict(val type: ConflictType, val reason: String) : SyncDecision()
}

/** Pure causal decision — mtime and size never pick a winner. */
fun decideSync(local: FileMeta?, remote: FileMeta): SyncDecision = decideSync(local, remote, null)

/** With a known baseline, a conflict where only one side changed is not a real conflict. */
fun decideSync(local: FileMeta?, remote: FileMeta, baseHash: String?): SyncDecision {
    if (local == null) {
        return if (remote.isTombstone) SyncDecision.SkipIdentical else SyncDecision.ApplyRemote
    }
    if (!local.isTombstone && !remote.isTombstone &&
        local.hash == remote.hash && local.size == remote.size
    ) {
        return SyncDecision.SkipIdentical
    }
    if (baseHash != null && !local.isTombstone && !remote.isTombstone) {
        if (local.hash == baseHash && remote.hash != baseHash) return SyncDecision.ApplyRemote
        if (remote.hash == baseHash && local.hash != baseHash) return SyncDecision.ApplyLocal
    }
    return when (local.vc.compare(remote.vc)) {
        VectorClockComparison.EQUAL -> when {
            local.state == remote.state && local.hash == remote.hash -> SyncDecision.SkipIdentical
            local.isTombstone && remote.isTombstone -> SyncDecision.SkipIdentical
            else -> SyncDecision.Conflict(
                ConflictType.SAME_VERSION,
                "Same version, different content",
            )
        }
        VectorClockComparison.A_DOMINATES -> when {
            // A dominating tombstone still has to be propagated: the remote
            // live file must be deleted, not silently skipped.
            local.isTombstone -> SyncDecision.ApplyLocal
            else -> SyncDecision.ApplyLocal
        }
        VectorClockComparison.B_DOMINATES -> SyncDecision.ApplyRemote
        VectorClockComparison.CONCURRENT -> when {
            local.isTombstone && remote.isTombstone -> SyncDecision.MergeTombstone(
                remote.copy(vc = local.vc.merge(remote.vc)),
            )
            local.renamedFrom != null || remote.renamedFrom != null -> SyncDecision.Conflict(
                ConflictType.RENAME_MODIFY,
                "Concurrent rename and modification",
            )
            local.isTombstone -> SyncDecision.Conflict(
                ConflictType.MODIFY_DELETE,
                "Local deleted, remote modified",
            )
            remote.isTombstone -> SyncDecision.Conflict(
                ConflictType.DELETE_MODIFY,
                "Remote deleted, local modified",
            )
            else -> SyncDecision.Conflict(
                ConflictType.MODIFY_MODIFY,
                "Concurrent modifications",
            )
        }
    }
}

/** Winning meta after a manual conflict resolution must dominate both sides. */
fun resolutionMeta(
    path: String,
    local: FileMeta,
    remote: FileMeta,
    choice: ConflictChoice,
    node: String,
    now: Long,
): FileMeta {
    val side = when (choice) {
        ConflictChoice.KEEP_REMOTE -> remote
        else -> local
    }
    val merged = local.vc.merge(remote.vc).increment(node)
    return FileMeta(
        path = path,
        state = side.state,
        vc = merged,
        hash = side.hash,
        size = side.size,
        updatedBy = node,
        updatedAt = now,
    )
}
