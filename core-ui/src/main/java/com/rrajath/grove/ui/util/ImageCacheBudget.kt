package com.rrajath.grove.coreui.ui.util

/**
 * Approximate KB budget for an image cache: one [divisor]th of the app heap,
 * clamped so both low-memory phones and large-heap devices get a sane limit.
 */
fun imageCacheBudgetKb(
    maxHeapBytes: Long = Runtime.getRuntime().maxMemory(),
    divisor: Int,
    floorKb: Long,
    ceilingKb: Long,
): Int = (maxHeapBytes / 1024 / divisor.coerceAtLeast(1)).coerceIn(floorKb, ceilingKb).toInt()
