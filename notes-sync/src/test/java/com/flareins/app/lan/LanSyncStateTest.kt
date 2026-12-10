package com.flareins.app.lan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class LanSyncStateTest {
    @Test
    fun baseManifestAndConflictsSurviveNewStoreInstance() {
        val context = RuntimeEnvironment.getApplication()
        val first = LanSyncState(context)
        first.clearConflicts()
        first.saveBase(mapOf("pages/a.md" to "hash-a"))
        first.addConflict(
            SyncConflictRecord(
                path = "pages/a.md",
                conflictPath = "pages/a-conflict-mobile.md",
                kind = "both-modified",
                localHash = "hash-local",
                remoteHash = "hash-remote",
                createdAt = 123,
            ),
        )

        val second = LanSyncState(context)
        assertEquals("hash-a", second.loadBase()["pages/a.md"])
        assertEquals("pages/a-conflict-mobile.md", second.loadConflicts().single().conflictPath)

        second.clearConflicts()
        assertTrue(LanSyncState(context).loadConflicts().isEmpty())
    }
}
