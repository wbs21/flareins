package com.rrajath.grove.ui.screens.settings

import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.onNodeWithText
import com.rrajath.grove.settings.ClockCardPlacement
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import com.rrajath.grove.settings.GroveSettings
import com.rrajath.grove.testing.TestGroveApplication
import com.rrajath.grove.ui.theme.GroveTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Settings › Clocking: its card placement dropdown. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = TestGroveApplication::class, qualifiers = "w411dp-h2000dp")
class SettingsClockingRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `the card placement dropdown writes through its setter`() {
        val writes = mutableListOf<ClockCardPlacement>()
        composeRule.setContent {
            GroveTheme {
                SettingsClockingScreen(GroveSettings(), {}, {}, {}, {}, {}, {}, onSetClockCardPlacement = { writes += it })
            }
        }
        composeRule.onNodeWithTag("settings_clock_card_placement").performScrollTo().performClick()
        composeRule.onNodeWithText("Sidebar").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(ClockCardPlacement.SIDEBAR), writes)
    }
}
