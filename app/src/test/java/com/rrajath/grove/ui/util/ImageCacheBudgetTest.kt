package com.rrajath.grove.ui.util

import org.junit.Assert.assertEquals
import org.junit.Test
import com.rrajath.grove.coreui.ui.util.imageCacheBudgetKb

class ImageCacheBudgetTest {

    @Test
    fun `budget scales with the heap and respects both clamps`() {
        val floor = 8L * 1024
        val ceiling = 64L * 1024

        assertEquals(floor.toInt(), imageCacheBudgetKb(64L * 1024 * 1024, 8, floor, ceiling))
        assertEquals(24 * 1024, imageCacheBudgetKb(192L * 1024 * 1024, 8, floor, ceiling))
        assertEquals(ceiling.toInt(), imageCacheBudgetKb(1024L * 1024 * 1024, 8, floor, ceiling))
        assertEquals(2048, imageCacheBudgetKb(32L * 1024 * 1024, 32, 2L * 1024, 16L * 1024))
    }
}
