package com.flareins.app.lan

import com.flareins.app.data.RecordBaseStore
import com.flareins.app.data.SyncMetaStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.io.File

@RunWith(RobolectricTestRunner::class)
class SyncTransactionTest {

    private val context = RuntimeEnvironment.getApplication()
    private val journal = File(context.filesDir, "lan/sync-transaction-test.json")

    @Test
    fun `rollback restores metadata base and records together`() {
        val meta = SyncMetaStore(context).apply { save(SyncMetaStore.State()) }
        val state = LanSyncState(context)
        val records = RecordBaseStore(File(context.filesDir, "lan/record-base-test.json"))
        val tx = SyncTransaction(journal, meta, state, records)
        journal.delete()

        state.saveBase(mapOf("a.md" to "old"))
        records.save("FlareIns/tasks/inbox.org", "old text")
        val snapshot = tx.begin()

        meta.set(
            FileMeta(
                path = "a.md",
                state = FileState.LIVE,
                vc = VectorClock(mapOf("phone" to 1L)),
                hash = "new",
                size = 3,
                updatedBy = "phone",
                updatedAt = 2L,
            ),
        )
        state.saveBase(mapOf("a.md" to "new"))
        records.save("FlareIns/tasks/inbox.org", "new text")
        tx.rollback(snapshot)

        assertEquals("old", state.loadBase()["a.md"])
        assertEquals("old text", records.load("FlareIns/tasks/inbox.org"))
        assertNull(meta.meta("a.md"))
        assertFalse(journal.exists())
    }

    @Test
    fun `commit keeps the new state and clears the journal`() {
        val meta = SyncMetaStore(context).apply { save(SyncMetaStore.State()) }
        val state = LanSyncState(context)
        val records = RecordBaseStore(File(context.filesDir, "lan/record-base-test-3.json"))
        val tx = SyncTransaction(journal, meta, state, records)
        journal.delete()

        state.saveBase(mapOf("a.md" to "old"))
        records.save("FlareIns/tasks/inbox.org", "old text")
        val snapshot = tx.begin()
        state.saveBase(mapOf("a.md" to "new"))
        records.save("FlareIns/tasks/inbox.org", "new text")
        tx.commit(snapshot)

        assertFalse(journal.exists())
        assertEquals("new", state.loadBase()["a.md"])
        assertEquals("new text", records.load("FlareIns/tasks/inbox.org"))

        // A later pass must not roll the committed state back.
        tx.begin()
        assertEquals("new", state.loadBase()["a.md"])
    }

    @Test
    fun `an unfinished pass is recovered on the next begin`() {
        val meta = SyncMetaStore(context).apply { save(SyncMetaStore.State()) }
        val state = LanSyncState(context)
        val records = RecordBaseStore(File(context.filesDir, "lan/record-base-test-2.json"))
        val tx = SyncTransaction(journal, meta, state, records)
        journal.delete()

        state.saveBase(mapOf("a.md" to "safe"))
        records.save("FlareIns/account/account.org", "safe text")
        tx.begin()
        state.saveBase(mapOf("a.md" to "half-written"))
        records.save("FlareIns/account/account.org", "half text")
        // Simulate a process kill: no commit, no rollback.
        assertTrue(journal.exists())

        val recovered = SyncTransaction(journal, meta, state, records)
        assertTrue(recovered.recoverIfNeeded())
        assertEquals("safe", state.loadBase()["a.md"])
        assertEquals("safe text", records.load("FlareIns/account/account.org"))
        assertFalse(journal.exists())
    }
}
