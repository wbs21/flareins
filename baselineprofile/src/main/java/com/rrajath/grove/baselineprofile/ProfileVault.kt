package com.rrajath.grove.baselineprofile

import android.content.Intent

/** Mirrors :macrobenchmark's launch hooks, but only the startup-profile needs them. */
internal object ProfileVault {
    const val TARGET_PACKAGE = "com.rrajath.grove.perf"

    private const val EXTRA_DIRECT_VAULT = "grove_test_direct_vault"
    private const val EXTRA_SEED = "grove_test_seed"

    fun Intent.withSeededVault(): Intent = apply {
        putExtra(EXTRA_DIRECT_VAULT, true)
        putExtra(EXTRA_SEED, true)
    }
}
