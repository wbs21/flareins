package com.flareins.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.thread
import kotlin.concurrent.withLock
import kotlinx.coroutines.runBlocking

/**
 * The engine's writes must serialize on the process-wide vault gate: a LAN
 * sync pass (or backup restore) holding the gate has to finish before an
 * editor save touches the same `.org` file, and a write issued *from inside*
 * the gate (sync and recovery do that) must not deadlock.
 */
@RunWith(RobolectricTestRunner::class)
class EngineWriteGateTest {

    private class ThreadGate : VaultWriteLock {
        private val lock = ReentrantLock()

        override suspend fun <T> withLock(block: suspend () -> T): T =
            withLockBlocking { runBlocking { block() } }

        override fun <T> withLockBlocking(block: () -> T): T = lock.withLock(block)
    }

    private fun engine(root: File, gate: VaultWriteLock): Engine = Engine(
        vaultRoot = File(root, "vault"),
        indexFile = File(root, "index/index.sqlite"),
        writeGate = gate,
    )

    @Test
    fun writeWaitsWhileAnotherWriterHoldsTheGate() {
        val root = File(System.getProperty("java.io.tmpdir"), "engine-gate-${System.nanoTime()}")
        root.mkdirs()
        val gate = ThreadGate()
        val engine = engine(root, gate)
        try {
            val held = CountDownLatch(1)
            val release = CountDownLatch(1)
            val holder = thread {
                gate.withLockBlocking {
                    held.countDown()
                    release.await(5, TimeUnit.SECONDS)
                    Unit
                }
            }
            assertTrue(held.await(2, TimeUnit.SECONDS))

            val wrote = AtomicBoolean(false)
            val writer = thread {
                engine.createNote("pages/blocked.md", "body")
                wrote.set(true)
            }

            Thread.sleep(300)
            assertFalse(
                "engine write must not commit while the gate is held elsewhere",
                wrote.get() || !writer.isAlive,
            )
            release.countDown()
            writer.join(5_000)
            holder.join(5_000)

            assertTrue(wrote.get())
            assertTrue(engine.vault.exists("pages/blocked.md"))
        } finally {
            engine.close()
            root.deleteRecursively()
        }
    }

    @Test
    fun writeIssuedInsideTheGateReentersInsteadOfDeadlocking() {
        val root = File(System.getProperty("java.io.tmpdir"), "engine-gate-reentry-${System.nanoTime()}")
        root.mkdirs()
        val gate = ThreadGate()
        val engine = engine(root, gate)
        try {
            // LAN sync and recovery restore hold the gate and write through the
            // engine; that nested acquisition must not wait on itself.
            gate.withLockBlocking {
                engine.createNote("pages/inside.md", "body")
            }
            assertEquals("body", engine.vault.read("pages/inside.md"))
        } finally {
            engine.close()
            root.deleteRecursively()
        }
    }
}
