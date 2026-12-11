package com.rrajath.grove.settings

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.rrajath.grove.testing.support.IsolatedPreferencesDataStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import com.rrajath.grove.coremodel.settings.GroveSettings

/** The device-local automatic-backup fields persist through [SettingsRepository]. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class AutoBackupSettingsTest {

    private val store = IsolatedPreferencesDataStore()
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val repo = SettingsRepository(ApplicationProvider.getApplicationContext(), scope, store.store)

    @After
    fun tearDown() {
        scope.cancel()
        store.close()
    }

    private fun current() = runBlocking { repo.settings.first() }

    /**
     * [SettingsRepository.settings] is shared with replay 1 and collected on an IO
     * scope, so right after an edit returns it can still replay the previous value.
     * Wait for the value carrying the last write instead.
     */
    private fun after(lastWrite: (GroveSettings) -> Boolean) =
        runBlocking { withTimeout(5_000) { repo.settings.first(lastWrite) } }

    @Test
    fun `defaults are off with no folder, status or hash`() {
        val s = current()
        assertFalse(s.autoBackupEnabled)
        assertEquals(1, s.autoBackupIntervalDays)
        assertEquals(60, s.autoBackupRetentionCount)
        assertEquals(30, s.autoBackupFullIntervalDays)
        assertEquals(10, s.autoBackupFullRetentionCount)
        assertNull(s.autoBackupLastFullAt)
        assertNull(s.autoBackupTreeUri)
        assertNull(s.autoBackupLastSuccessAt)
        assertFalse(s.autoBackupLastError)
        assertNull(s.autoBackupLastErrorMessage)
        assertNull(s.autoBackupLastHash)
    }

    @Test
    fun `interval persists and is clamped to one to ninety days`() = runBlocking {
        repo.setAutoBackupIntervalDays(14)
        assertEquals(14, after { it.autoBackupIntervalDays == 14 }.autoBackupIntervalDays)

        repo.setAutoBackupIntervalDays(0)
        assertEquals(1, after { it.autoBackupIntervalDays == 1 }.autoBackupIntervalDays)

        repo.setAutoBackupIntervalDays(365)
        assertEquals(90, after { it.autoBackupIntervalDays == 90 }.autoBackupIntervalDays)
    }

    @Test
    fun `retention persists and is clamped to one to one hundred`() = runBlocking {
        repo.setAutoBackupRetentionCount(5)
        assertEquals(5, after { it.autoBackupRetentionCount == 5 }.autoBackupRetentionCount)

        repo.setAutoBackupRetentionCount(0)
        assertEquals(1, after { it.autoBackupRetentionCount == 1 }.autoBackupRetentionCount)

        repo.setAutoBackupRetentionCount(500)
        assertEquals(100, after { it.autoBackupRetentionCount == 100 }.autoBackupRetentionCount)
    }

    @Test
    fun `toggle and folder persist`() = runBlocking {
        repo.setAutoBackupEnabled(true)
        repo.setAutoBackupTreeUri("content://tree/backup")
        val s = after { it.autoBackupTreeUri != null }
        assertTrue(s.autoBackupEnabled)
        assertEquals("content://tree/backup", s.autoBackupTreeUri)
    }

    @Test
    fun `a success records time and hash and clears the error`() = runBlocking {
        repo.setAutoBackupTreeUri(TREE)
        repo.recordAutoBackupFailure(TREE, "disk full")
        val failed = after { it.autoBackupLastError }
        assertTrue(failed.autoBackupLastError)
        assertEquals("disk full", failed.autoBackupLastErrorMessage)

        repo.recordAutoBackupSuccess(TREE, at = 1234L, hash = "abc")
        val s = after { it.autoBackupLastSuccessAt != null }
        assertEquals(1234L, s.autoBackupLastSuccessAt)
        assertEquals("abc", s.autoBackupLastHash)
        assertFalse(s.autoBackupLastError)
        assertNull(s.autoBackupLastErrorMessage)
    }

    @Test
    fun `a failure sets the error and drops the hash so the next attempt writes`() = runBlocking {
        repo.setAutoBackupTreeUri(TREE)
        repo.recordAutoBackupSuccess(TREE, at = 1L, hash = "abc")
        repo.recordAutoBackupFailure(TREE)
        val s = after { it.autoBackupLastError }
        assertTrue(s.autoBackupLastError)
        assertNull(s.autoBackupLastHash)
        assertEquals(1L, s.autoBackupLastSuccessAt)
    }

    @Test
    fun `picking a different folder resets the status so the new folder gets written`() = runBlocking {
        repo.setAutoBackupTreeUri("content://tree/a")
        repo.recordAutoBackupSuccess("content://tree/a", at = 1L, hash = "abc")
        repo.recordAutoBackupFailure("content://tree/a")
        repo.setAutoBackupTreeUri("content://tree/b")
        val s = after { it.autoBackupTreeUri == "content://tree/b" }
        assertEquals("content://tree/b", s.autoBackupTreeUri)
        assertNull(s.autoBackupLastHash)
        assertNull(s.autoBackupLastSuccessAt)
        assertFalse(s.autoBackupLastError)
    }

    @Test
    fun `a write that finishes after a folder switch doesn't touch the new folder's status`() = runBlocking {
        repo.setAutoBackupTreeUri("content://tree/a")
        repo.setAutoBackupTreeUri("content://tree/b")
        repo.recordAutoBackupSuccess("content://tree/a", at = 5L, hash = "late")
        repo.recordAutoBackupFailure("content://tree/a")
        // A marker write on the same store, so the read below sees everything before it.
        repo.setAutoBackupEnabled(true)
        val s = after { it.autoBackupEnabled }
        assertNull(s.autoBackupLastHash)
        assertNull(s.autoBackupLastSuccessAt)
        assertFalse(s.autoBackupLastError)
    }

    @Test
    fun `current reflects an edit as soon as it returns`() = runBlocking {
        repeat(20) { i ->
            repo.setAutoBackupTreeUri("content://tree/$i")
            assertEquals("content://tree/$i", repo.current().autoBackupTreeUri)
        }
    }

    private companion object {
        const val TREE = "content://tree/backup"
    }
}
