package com.flareins.app.lan

import com.flareins.app.data.NotesSyncSettings
import com.flareins.app.data.SyncMetaStore
import com.flareins.app.data.VaultVerifier

/** Daily tombstone collection, gated by verification and unresolved conflicts. */
class SyncGc(
    private val settings: NotesSyncSettings,
    private val state: LanSyncState,
    private val metaStore: SyncMetaStore,
    private val verifier: VaultVerifier,
    private val recordMerger: RecordMerger?,
    private val onDelayed: () -> Unit,
    private val onSkipped: (Int) -> Unit,
    private val audit: (String) -> Unit,
) {
    fun runIfDue(now: Long = System.currentTimeMillis()) {
        if (now - settings.lastSyncGcAt < 24 * 60 * 60 * 1000L) return
        if (state.loadConflicts().any { !it.resolved }) {
            onDelayed()
            return
        }
        val causal = metaStore.load()
        val issues = verifier.verify(causal.metas)
        if (issues.isNotEmpty()) {
            onSkipped(issues.size)
            return
        }
        val knowledge = causal.peerKnowledge.values + causal.ownClock
        val minVector = VectorClock.minimum(knowledge)
        val removed = metaStore.collectTombstones(
            minVector,
            now - RecordMerger.TOMBSTONE_GRACE_MS,
        )
        val oldestPeerSync = settings.lanDeviceSyncAt.values.minOrNull() ?: Long.MAX_VALUE
        val recordRemoved = recordMerger?.collectTombstones(oldestPeerSync, now) ?: 0
        settings.lastSyncGcAt = now
        if (removed > 0 || recordRemoved > 0) {
            audit("collected $removed file and $recordRemoved record tombstones")
        }
    }
}
