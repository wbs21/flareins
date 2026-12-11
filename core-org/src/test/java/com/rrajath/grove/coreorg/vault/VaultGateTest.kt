package com.rrajath.grove.coreorg.vault

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class VaultGateTest {

    @Test
    fun `write lock serializes overlapping writers`() = runTest {
        val gate = VaultGate()
        val firstEntered = CompletableDeferred<Unit>()
        val releaseFirst = CompletableDeferred<Unit>()
        val order = mutableListOf<String>()

        val first = launch {
            gate.withWriteLock {
                order += "first:in"
                firstEntered.complete(Unit)
                releaseFirst.await()
                order += "first:out"
            }
        }
        firstEntered.await()

        val secondEntered = CompletableDeferred<Unit>()
        val second = launch {
            gate.withWriteLock {
                order += "second:in"
                secondEntered.complete(Unit)
            }
        }

        runCurrent()
        assertFalse("second writer must wait for the first", secondEntered.isCompleted)

        releaseFirst.complete(Unit)
        first.join()
        second.join()

        assertEquals(listOf("first:in", "first:out", "second:in"), order)
    }

    @Test
    fun `publish fans a change out to collectors`() = runTest {
        val gate = VaultGate()
        val received = async { gate.changes.first() }
        runCurrent()

        gate.publish(VaultChange.Updated("notes/a.org", revision = "1:2"))

        assertEquals(VaultChange.Updated("notes/a.org", revision = "1:2"), received.await())
    }

    @Test
    fun `publish is non-blocking without collectors`() {
        val gate = VaultGate()
        assertTrue(runCatching { gate.publish(VaultChange.Deleted("a.org")) }.isSuccess)
    }
}
