package com.flareins.app.lan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncMetadataTest {
    private fun live(path: String, vc: VectorClock, hash: String) = FileMeta(
        path = path,
        state = FileState.LIVE,
        vc = vc,
        hash = hash,
        size = 10L,
        updatedBy = "phone",
        updatedAt = 100L,
    )

    private fun deleted(path: String, vc: VectorClock) = FileMeta(
        path = path,
        state = FileState.DELETED,
        vc = vc,
        hash = "",
        size = 0L,
        updatedBy = "phone",
        updatedAt = 100L,
    )

    @Test
    fun singleSidedChangeAdoptsChangedSideWhenBaselineKnown() {
        val concurrent = VectorClock(mapOf("phone" to 2L, "desktop" to 2L))
        val local = live("pages/a.md", concurrent, "new-local")
        val remote = live("pages/a.md", concurrent, "base")

        assertEquals(SyncDecision.ApplyLocal, decideSync(local, remote, "base"))
        assertEquals(SyncDecision.ApplyRemote, decideSync(remote, local, "base"))
        assertTrue(decideSync(local, remote, null) is SyncDecision.Conflict)
    }

    @Test
    fun newerCausalVersionWins() {
        val old = live("pages/a.md", VectorClock(mapOf("phone" to 1L)), "old")
        val new = live("pages/a.md", VectorClock(mapOf("phone" to 2L)), "new")
        assertEquals(SyncDecision.ApplyRemote, decideSync(old, new))
        assertEquals(SyncDecision.ApplyLocal, decideSync(new, old))
    }

    @Test
    fun concurrentEditsAreConflicts() {
        val local = live("pages/a.md", VectorClock(mapOf("phone" to 2L)), "local")
        val remote = live("pages/a.md", VectorClock(mapOf("desktop" to 2L)), "remote")
        val decision = decideSync(local, remote)
        assertTrue(decision is SyncDecision.Conflict)
        assertEquals(ConflictType.MODIFY_MODIFY, (decision as SyncDecision.Conflict).type)
    }

    @Test
    fun tombstoneDominatesOlderLiveVersion() {
        val tombstone = deleted("pages/a.md", VectorClock(mapOf("phone" to 3L)))
        val stale = live("pages/a.md", VectorClock(mapOf("phone" to 2L)), "stale")
        assertEquals(SyncDecision.ApplyLocal, decideSync(tombstone, stale))
        assertEquals(SyncDecision.ApplyRemote, decideSync(stale, tombstone))
    }

    @Test
    fun changedLocalContentAdvancesClockBeforeComparison() {
        val previous = live("pages/a.md", VectorClock(mapOf("phone" to 4L)), "old")
        var advanced = 0
        val result = reconcileLocalMeta(
            path = "pages/a.md",
            hash = "new",
            size = 10L,
            existing = previous,
            node = "phone",
            now = 200L,
            nextClock = {
                advanced++
                previous.vc.increment("phone")
            },
        )

        assertTrue(result.changed)
        assertEquals(1, advanced)
        assertEquals(VectorClock(mapOf("phone" to 5L)), result.meta.vc)
        assertEquals("new", result.meta.hash)
    }

    @Test
    fun unchangedLocalContentKeepsClock() {
        val previous = live("pages/a.md", VectorClock(mapOf("phone" to 4L)), "same")
        var advanced = 0
        val result = reconcileLocalMeta(
            path = "pages/a.md",
            hash = "same",
            size = previous.size,
            existing = previous,
            node = "phone",
            now = 200L,
            nextClock = {
                advanced++
                previous.vc.increment("phone")
            },
        )

        assertTrue(!result.changed)
        assertEquals(0, advanced)
        assertEquals(previous.vc, result.meta.vc)
    }

    @Test
    fun concurrentTombstonesMergeSilently() {
        val local = deleted("pages/a.md", VectorClock(mapOf("phone" to 2L)))
        val remote = deleted("pages/a.md", VectorClock(mapOf("desktop" to 2L)))
        val decision = decideSync(local, remote)
        assertTrue(decision is SyncDecision.MergeTombstone)
        assertEquals(2L, (decision as SyncDecision.MergeTombstone).meta.vc.get("phone"))
        assertEquals(2L, decision.meta.vc.get("desktop"))
    }

    @Test
    fun resolutionVersionDominatesBothSides() {
        val local = live("pages/a.md", VectorClock(mapOf("phone" to 2L)), "local")
        val remote = live("pages/a.md", VectorClock(mapOf("desktop" to 2L)), "remote")
        val resolved = resolutionMeta(
            path = "pages/a.md",
            local = local,
            remote = remote,
            choice = ConflictChoice.KEEP_REMOTE,
            node = "phone",
            now = 500L,
        )
        assertEquals("remote", resolved.hash)
        assertEquals(
            VectorClockComparison.A_DOMINATES,
            resolved.vc.compare(local.vc),
        )
        assertEquals(
            VectorClockComparison.A_DOMINATES,
            resolved.vc.compare(remote.vc),
        )
    }
}
