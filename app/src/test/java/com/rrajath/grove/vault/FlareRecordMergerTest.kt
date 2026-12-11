package com.rrajath.grove.vault

import com.flareins.engine.Engine
import com.flareins.record.FlareRecordMerger
import com.rrajath.grove.testing.TestGroveApplication
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(application = TestGroveApplication::class, sdk = [34])
class FlareRecordMergerTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var engine: Engine
    private lateinit var merger: FlareRecordMerger

    @Before
    fun setUp() {
        engine = Engine(
            vaultRoot = tmp.newFolder("vault"),
            indexFile = File(tmp.root, "index.sqlite"),
        )
        merger = FlareRecordMerger("FlareIns") { engine }
    }

    @After
    fun tearDown() {
        engine.close()
    }

    @Test
    fun `only Flare record libraries are handled`() {
        assertTrue(merger.handles("FlareIns/tasks/inbox.org"))
        assertTrue(merger.handles("FlareIns/tasks/sync-tombstones.json"))
        assertTrue(merger.handles("FlareIns/checkins/reading.org"))
        assertTrue(merger.handles("FlareIns/account/account.org"))
        assertFalse(merger.handles("FlareIns/notes/idea.md"))
        assertFalse(merger.handles("Projects/plan.org"))
    }

    @Test
    fun `task conflicts merge deterministically`() {
        val a = "* TODO Buy milk\nDEADLINE: <2026-01-10 Sat>\nold\n"
        val b = "* TODO Buy milk\nDEADLINE: <2026-02-10 Tue>\nnew\n"

        val merged = merger.merge("FlareIns/tasks/inbox.org", null, a, b)

        assertEquals(merged, merger.merge("FlareIns/tasks/inbox.org", null, b, a))
        assertTrue(merged!!.contains("new"))
    }

    @Test
    fun `check-in conflicts keep the larger project`() {
        val a = "#+TITLE: Reading\n* 2026-12\n- [2026-12-08]\n"
        val b = "#+TITLE: Reading\n* 2026-12\n- [2026-12-08]\n- [2026-12-07]\n"

        val merged = merger.merge("FlareIns/checkins/reading.org", null, a, b)

        assertEquals(b, merged)
        assertEquals(merged, merger.merge("FlareIns/checkins/reading.org", null, b, a))
    }

    @Test
    fun `deleted task ids are journaled and stop a later resurrect`() {
        val base = "* TODO Buy milk\n:PROPERTIES:\n:ID: task-1\n:END:\n"
        val local = ""
        val remote = base

        val merged = merger.merge("FlareIns/tasks/inbox.org", base, local, remote)

        assertFalse(merged!!.contains("Buy milk"))
        val journal = engine.vault.read("FlareIns/tasks/sync-tombstones.json")
        assertTrue(journal.contains("task-1"))

        val newPeer = "* TODO Buy milk\n:PROPERTIES:\n:ID: task-1\n:END:\n"
        val second = merger.merge("FlareIns/tasks/inbox.org", null, newPeer, newPeer)
        assertFalse(second!!.contains("Buy milk"))
    }

    @Test
    fun `tombstone journals merge as a union`() {
        val a = "{\"format\":1,\"deleted\":[\"task-1\"]}\n"
        val b = "{\"format\":1,\"deleted\":[\"task-2\"]}\n"

        val merged = merger.merge("FlareIns/tasks/sync-tombstones.json", null, a, b)

        assertEquals(merged, merger.merge("FlareIns/tasks/sync-tombstones.json", null, b, a))
        assertTrue(merged!!.contains("task-1"))
        assertTrue(merged.contains("task-2"))
    }

    @Test
    fun `record tombstones wait for the grace period and every peer`() {
        val now = 2L * com.flareins.app.lan.RecordMerger.TOMBSTONE_GRACE_MS
        val oldAt = now - com.flareins.app.lan.RecordMerger.TOMBSTONE_GRACE_MS - 1
        val recentAt = now - 1_000L
        val path = "FlareIns/tasks/sync-tombstones.json"
        engine.vault.write(
            "{\"format\":2,\"deleted\":{\"old\":$oldAt,\"recent\":$recentAt}}\n",
            path,
        )

        assertEquals(0, merger.collectTombstones(allPeersSyncedAt = oldAt - 1, now = now))
        assertTrue(engine.vault.read(path).contains("old"))

        assertEquals(1, merger.collectTombstones(allPeersSyncedAt = oldAt, now = now))
        val remaining = engine.vault.read(path)
        assertFalse(remaining.contains("\"old\""))
        assertTrue(remaining.contains("recent"))
    }
}
