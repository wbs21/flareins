package com.flareins.app.data

import com.flareins.app.lan.FileMeta
import com.flareins.app.lan.FileState
import com.flareins.app.lan.VectorClock
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class SyncMetaStoreTest {

    private val context = RuntimeEnvironment.getApplication()

    @Test
    fun `file tombstones need both peer knowledge and the grace period`() {
        val store = SyncMetaStore(context)
        store.save(SyncMetaStore.State())
        store.set(
            FileMeta(
                path = "old.md",
                state = FileState.DELETED,
                vc = VectorClock(mapOf("phone" to 1L)),
                hash = "",
                size = 0,
                updatedBy = "phone",
                updatedAt = 1_000L,
            ),
        )
        store.set(
            FileMeta(
                path = "recent.md",
                state = FileState.DELETED,
                vc = VectorClock(mapOf("phone" to 2L)),
                hash = "",
                size = 0,
                updatedBy = "phone",
                updatedAt = 10_000L,
            ),
        )

        // Both tombstones are known, but only the old one is past the cutoff.
        assertEquals(1, store.collectTombstones(VectorClock(mapOf("phone" to 2L)), 5_000L))
        assertEquals(setOf("recent.md"), store.tombstones().map { it.path }.toSet())

        // Seen by every peer but inside the grace window: keep it.
        assertEquals(0, store.collectTombstones(VectorClock(mapOf("phone" to 2L)), 9_000L))
        assertEquals(setOf("recent.md"), store.tombstones().map { it.path }.toSet())

        // Grace period passed but no peer knowledge yet: keep it.
        assertEquals(0, store.collectTombstones(VectorClock(), 20_000L))
        assertEquals(setOf("recent.md"), store.tombstones().map { it.path }.toSet())

        // Both conditions now hold.
        assertEquals(1, store.collectTombstones(VectorClock(mapOf("phone" to 2L)), 20_000L))
        assertEquals(emptySet<String>(), store.tombstones().map { it.path }.toSet())
    }
}
