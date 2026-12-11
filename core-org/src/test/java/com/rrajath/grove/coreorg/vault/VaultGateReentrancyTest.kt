package com.rrajath.grove.coreorg.vault

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

class VaultGateReentrancyTest {

    @Test
    fun blockingWriteFromInsideTheGateReenters() = runBlocking {
        val gate = VaultGate()
        var ran = false
        gate.withWriteLock {
            // What a sync pass does: hold the gate, then call the synchronous
            // notes engine, which asks for the same gate on the same thread.
            gate.withWriteLockBlocking { ran = true }
        }
        assertTrue(ran)
    }

    @Test
    fun nestedSuspendWriteReenters() = runBlocking {
        val gate = VaultGate()
        var depth = 0
        gate.withWriteLock {
            depth++
            gate.withWriteLock { depth++ }
        }
        assertEquals(2, depth)
    }

    @Test
    fun blockingWriteFromAnotherThreadWaitsForTheGate() = runBlocking {
        val gate = VaultGate()
        val held = CountDownLatch(1)
        val release = CountDownLatch(1)
        val holder = launch(Dispatchers.Default) {
            gate.withWriteLock {
                held.countDown()
                while (release.count > 0L) delay(10)
            }
        }
        assertTrue(held.await(2, TimeUnit.SECONDS))

        val wrote = AtomicBoolean(false)
        val writer = thread {
            gate.withWriteLockBlocking { wrote.set(true); Unit }
        }
        assertTrue("writer must wait for the gate", wrote.get().not() && writer.isAlive)

        release.countDown()
        writer.join(5_000)
        holder.join()
        assertTrue(wrote.get())
    }

    @Test
    fun gateIsReportedHeldOnlyWhileALockIsInFlight() {
        val gate = VaultGate()
        assertFalse(gate.isHeld)
        gate.withWriteLockBlocking { assertTrue(gate.isHeld) }
        assertFalse(gate.isHeld)
    }
}
