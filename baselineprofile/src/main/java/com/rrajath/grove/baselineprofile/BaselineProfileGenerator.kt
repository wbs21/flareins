package com.rrajath.grove.baselineprofile

import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.rrajath.grove.baselineprofile.ProfileVault.TARGET_PACKAGE
import com.rrajath.grove.baselineprofile.ProfileVault.withSeededVault
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Baseline-profile journeys against the current FlareIns home surface. The old
 * Notebooks/Outline journeys were removed with that UI; the profile still needs
 * to be generated on a real API 33+ device because ART profile output is
 * device/runtime specific.
 */
@RunWith(AndroidJUnit4::class)
class BaselineProfileGenerator {

    @get:Rule
    val rule = BaselineProfileRule()

    @Test
    fun startup() = rule.collect(
        packageName = TARGET_PACKAGE,
        includeInStartupProfile = true,
    ) {
        pressHome()
        startActivityAndWait { it.withSeededVault() }
        device.waitForIdle(5_000)
    }
}
