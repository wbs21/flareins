package com.flareins.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class RecordBaseStoreTest {

    @Test
    fun `snapshot and restore roll back record baselines`() {
        val file = File(System.getProperty("java.io.tmpdir"), "record-base-${System.nanoTime()}.json")
        try {
            val store = RecordBaseStore(file)
            store.save("FlareIns/tasks/inbox.org", "first")
            val snapshot = store.snapshot()
            store.save("FlareIns/tasks/inbox.org", "second")
            store.save("FlareIns/account/account.org", "account")
            assertEquals("second", store.load("FlareIns/tasks/inbox.org"))

            store.restore(snapshot)

            assertEquals("first", store.load("FlareIns/tasks/inbox.org"))
            assertNull(store.load("FlareIns/account/account.org"))
        } finally {
            file.delete()
        }
    }
}
