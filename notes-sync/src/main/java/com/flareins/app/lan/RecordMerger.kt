package com.flareins.app.lan

/**
 * Record-level merge hook for Flare-owned Org libraries. The sync service only
 * handles transport; the app supplies the task/check-in/account semantics.
 *
 * [merge] must be commutative: `merge(path, base, a, b)` and
 * `merge(path, base, b, a)` must return the same text. [baseText] is the last
 * synced version, or null before the first successful sync. Returning null
 * falls back to file-level sync.
 */
interface RecordMerger {
    /** True for task, check-in and accounting files that need record semantics. */
    fun handles(path: String): Boolean

    fun merge(path: String, baseText: String?, aText: String, bText: String): String?

    /** Synced tombstone journals that must be read before record merges. */
    fun journalPaths(): List<String> = emptyList()

    /**
     * Drops record tombstones older than the grace period once every known
     * peer has synced after their deletion. [allPeersSyncedAt] is the oldest
     * last-sync timestamp among known peers, or [Long.MAX_VALUE] when there are
     * none. Returns the number of removed tombstones.
     */
    fun collectTombstones(allPeersSyncedAt: Long, now: Long): Int = 0

    companion object {
        const val TOMBSTONE_GRACE_MS = 30L * 24 * 60 * 60 * 1000
    }
}
