package com.flareins.app.lan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VectorClockTest {
    @Test
    fun compareDetectsCausalityAndConcurrency() {
        val a = VectorClock(mapOf("phone" to 2L, "desktop" to 1L))
        val ahead = a.increment("phone")
        val other = VectorClock(mapOf("phone" to 1L, "desktop" to 2L))

        assertEquals(VectorClockComparison.A_DOMINATES, a.compare(VectorClock(mapOf("phone" to 1L))))
        assertEquals(VectorClockComparison.B_DOMINATES, a.compare(ahead))
        assertEquals(VectorClockComparison.CONCURRENT, a.compare(other))
        assertEquals(VectorClockComparison.EQUAL, a.compare(a))
    }

    @Test
    fun mergeAndLeqWorkWithMissingComponents() {
        val a = VectorClock(mapOf("phone" to 3L))
        val b = VectorClock(mapOf("desktop" to 2L))
        val merged = a.merge(b)
        assertEquals(3L, merged.get("phone"))
        assertEquals(2L, merged.get("desktop"))
        assertTrue(a.leq(merged))
        assertFalse(merged.leq(a))
    }

    @Test
    fun minimumUsesZeroForMissingComponents() {
        val min = VectorClock.minimum(
            listOf(
                VectorClock(mapOf("phone" to 3L, "desktop" to 4L)),
                VectorClock(mapOf("phone" to 2L)),
            ),
        )
        assertEquals(2L, min.get("phone"))
        assertEquals(0L, min.get("desktop"))
    }

    @Test
    fun zeroComponentsAreDroppedAndKeyIsStable() {
        val clock = VectorClock(mapOf("phone" to 1L, "desktop" to 2L))
        val cleared = clock.with("phone", 0)
        assertFalse(cleared.clocks.containsKey("phone"))
        assertEquals("desktop:2|phone:1", clock.key())
    }
}
