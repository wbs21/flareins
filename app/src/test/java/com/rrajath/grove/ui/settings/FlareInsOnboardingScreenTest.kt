package com.rrajath.grove.ui.settings

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.rrajath.grove.testing.TestGroveApplication
import com.rrajath.grove.ui.support.setGroveContent
import com.rrajath.grove.vault.VaultLocation
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = TestGroveApplication::class, qualifiers = "w411dp-h891dp")
class FlareInsOnboardingScreenTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun `offers a vault folder or app storage`() {
        composeRule.setGroveContent {
            FlareInsOnboardingScreen(onDone = {})
        }

        composeRule.onNodeWithText("Choose your vault").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Choose a folder").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Use app storage").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `app storage finishes onboarding`() {
        VaultLocation.clear(composeRule.activity)
        var done = false
        composeRule.setGroveContent {
            FlareInsOnboardingScreen(onDone = { done = true })
        }

        composeRule.onNodeWithText("Use app storage").performScrollTo().performClick()
        composeRule.waitUntil(timeoutMillis = 3_000) { done }
        assertTrue(done)
    }
}
