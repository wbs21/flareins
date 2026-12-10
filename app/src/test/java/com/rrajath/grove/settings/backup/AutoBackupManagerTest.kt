package com.rrajath.grove.settings.backup

import com.rrajath.grove.coremodel.AppDispatchers
import com.rrajath.grove.coremodel.settings.GroveSettings
import com.rrajath.grove.coremodel.settings.SettingsSource
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AutoBackupManagerTest {

    private val dispatcher = StandardTestDispatcher()
    private val enabled = GroveSettings(autoBackupEnabled = true, autoBackupTreeUri = "content://tree/backup")

    private val settings = MutableStateFlow(enabled)
    private var content = "backup-1".toByteArray()
    private val writer = FakeBackupWriter()
    private var now = 1_000L

    /** Mirrors SettingsRepository: recording status is itself a settings emission. */
    private val status = object : AutoBackupStatusSink {
        override suspend fun recordAutoBackupSuccess(treeUri: String, at: Long, hash: String) = settings.update {
            if (it.autoBackupTreeUri != treeUri) it
            else it.copy(autoBackupLastSuccessAt = at, autoBackupLastHash = hash, autoBackupLastError = false)
        }

        override suspend fun recordAutoBackupFailure(treeUri: String) = settings.update {
            if (it.autoBackupTreeUri != treeUri) it else it.copy(autoBackupLastError = true, autoBackupLastHash = null)
        }
    }

    private fun TestScope.manager(contentSource: AutoBackupContent = AutoBackupContent { content }): AutoBackupManager {
        val m = AutoBackupManager(
            scope = backgroundScope,
            settings = object : SettingsSource { override val settings = this@AutoBackupManagerTest.settings },
            content = contentSource,
            writer = writer,
            status = status,
            dispatchers = AppDispatchers(main = dispatcher, io = dispatcher, default = dispatcher),
            clock = { now },
        )
        m.start()
        return m
    }

    /** advanceUntilIdle stops once only backgroundScope work is left, so move the clock explicitly. */
    private fun TestScope.settle() {
        advanceTimeBy(10_000)
        runCurrent()
    }

    @Test
    fun `a change before the interval does not write`() = runTest(dispatcher) {
        manager()
        settle()
        writer.writes.clear()

        content = "backup-2".toByteArray()
        settle()
        assertEquals(0, writer.writes.size)
    }

    @Test
    fun `a due interval writes the latest content`() = runTest(dispatcher) {
        val m = manager()
        settle()
        writer.writes.clear()

        content = "backup-2".toByteArray()
        now += 7L * 24L * 60L * 60L * 1000L
        m.backupIfDue()
        settle()
        assertEquals(1, writer.writes.size)
        assertArrayEquals(content, writer.writes.single().second)
    }

    @Test
    fun `a one-day interval is not due after an hour`() = runTest(dispatcher) {
        settings.value = enabled.copy(autoBackupIntervalDays = 1, autoBackupLastSuccessAt = 1_000L)
        manager()
        settle()
        assertEquals(0, writer.writes.size)
    }

    @Test
    fun `first emission writes after the debounce and records success`() = runTest(dispatcher) {
        manager()
        settle()
        assertEquals(1, writer.writes.size)
        assertEquals("content://tree/backup", writer.writes.single().first)
        assertArrayEquals(content, writer.writes.single().second)
        assertEquals(1_000L, settings.value.autoBackupLastSuccessAt)
        assertEquals(AutoBackupManager.sha256(writer.writes.single().second), settings.value.autoBackupLastHash)
    }

    @Test
    fun `unchanged content is not written again`() = runTest(dispatcher) {
        val m = manager()
        settle()
        writer.writes.clear()

        m.flush()
        settle()
        assertEquals(0, writer.writes.size)
    }

    @Test
    fun `settings outside the backup do not trigger a write`() = runTest(dispatcher) {
        manager()
        settle()
        writer.writes.clear()

        settings.update { it.copy(vaultTreeUri = "content://vault", onboardingDone = true) }
        settle()
        assertEquals(0, writer.writes.size)
    }

    @Test
    fun `disabled produces no write`() = runTest(dispatcher) {
        settings.value = enabled.copy(autoBackupEnabled = false)
        val m = manager()
        content = "backup-2".toByteArray()
        settle()
        m.flush()
        settle()
        assertEquals(0, writer.writes.size)
    }

    @Test
    fun `no folder produces no write`() = runTest(dispatcher) {
        settings.value = enabled.copy(autoBackupTreeUri = null)
        val m = manager()
        content = "backup-2".toByteArray()
        settle()
        m.flush()
        settle()
        assertEquals(0, writer.writes.size)
    }

    @Test
    fun `turning the toggle off stops a pending write`() = runTest(dispatcher) {
        manager()
        settle()
        writer.writes.clear()

        content = "backup-2".toByteArray()
        advanceTimeBy(500)
        settings.update { it.copy(autoBackupEnabled = false) }
        settle()
        assertEquals(0, writer.writes.size)
    }

    @Test
    fun `flush writes pending content immediately and the later check does not write again`() = runTest(dispatcher) {
        val m = manager()
        settle()
        writer.writes.clear()

        content = "backup-2".toByteArray()
        runCurrent()
        m.flush()
        assertEquals(1, writer.writes.size)
        assertArrayEquals(content, writer.writes.single().second)

        settle()
        assertEquals(1, writer.writes.size)
    }

    @Test
    fun `a persisted hash matching on start produces no write`() = runTest(dispatcher) {
        settings.value = enabled.copy(autoBackupLastHash = AutoBackupManager.sha256(content))
        manager()
        settle()
        assertEquals(0, writer.writes.size)
    }

    @Test
    fun `a persisted hash differing on start produces one write`() = runTest(dispatcher) {
        settings.value = enabled.copy(autoBackupLastHash = "stale")
        manager()
        settle()
        assertEquals(1, writer.writes.size)
    }

    @Test
    fun `content that is not ready produces no write`() = runTest(dispatcher) {
        manager(contentSource = AutoBackupContent { null })
        settle()
        assertEquals(0, writer.attempts)
        assertEquals(null, settings.value.autoBackupLastSuccessAt)
    }

    @Test
    fun `writer failure sets the error flag and the next success clears it`() = runTest(dispatcher) {
        writer.fail = true
        val m = manager()
        settle()
        assertTrue(settings.value.autoBackupLastError)
        assertEquals(1, writer.attempts)

        writer.fail = false
        m.flush(force = true)
        assertFalse(settings.value.autoBackupLastError)
        assertEquals(1, writer.writes.size)
    }

    @Test
    fun `a deleted file is written again at start even though the content is unchanged`() = runTest(dispatcher) {
        settings.value = enabled.copy(
            autoBackupLastHash = AutoBackupManager.sha256(content),
            autoBackupLastSuccessAt = 1L,
        )
        writer.present = false
        manager()
        settle()
        assertEquals(1, writer.writes.size)
        assertArrayEquals(content, writer.writes.single().second)
    }

    @Test
    fun `a present file with a matching hash is left alone at start`() = runTest(dispatcher) {
        settings.value = enabled.copy(
            autoBackupLastHash = AutoBackupManager.sha256(content),
            autoBackupLastSuccessAt = 1L,
        )
        manager()
        settle()
        assertEquals(0, writer.writes.size)
    }

    @Test
    fun `forced flush rewrites content matching the last write`() = runTest(dispatcher) {
        val m = manager()
        settle()
        writer.writes.clear()
        m.flush()
        assertEquals(0, writer.writes.size)
        m.flush(force = true)
        assertEquals(1, writer.writes.size)
    }

    private class FakeBackupWriter : BackupWriter {
        val writes = mutableListOf<Pair<String, ByteArray>>()
        var attempts = 0
        var fail = false
        var present = true
        override suspend fun write(treeUri: String, bytes: ByteArray): Result<Unit> {
            attempts++
            if (fail) return Result.failure(java.io.IOException("boom"))
            writes += treeUri to bytes
            present = true
            return Result.success(Unit)
        }

        override suspend fun exists(treeUri: String) = present
    }
}
