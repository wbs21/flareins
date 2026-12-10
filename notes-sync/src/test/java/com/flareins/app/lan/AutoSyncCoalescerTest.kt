package com.flareins.app.lan

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class AutoSyncCoalescerTest {
    @Test
    fun burstsWithinTtlAreCoalescedAndClockSkewCannotReenable() {
        val state = LanSyncState(RuntimeEnvironment.getApplication())
        val start = 1_000_000L
        assertTrue(state.tryAcquireAutoSync(start, 30_000L))
        assertFalse(state.tryAcquireAutoSync(start + 1_000L, 30_000L))
        assertTrue(state.tryAcquireAutoSync(start + 31_000L, 30_000L))
        assertFalse(state.tryAcquireAutoSync(start + 500L, 30_000L))
    }
}
