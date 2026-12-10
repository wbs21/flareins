package com.rrajath.grove.account

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.rrajath.grove.accountfeature.account.AccountHomeScreen
import com.rrajath.grove.testing.TestGroveApplication
import com.rrajath.grove.coreui.ui.components.FlareInsTopBar
import com.rrajath.grove.coreui.ui.theme.GroveTheme
import com.rrajath.grove.vault.JvmFileStore
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = TestGroveApplication::class, qualifiers = "zh-rCN-w411dp-h891dp")
class AccountHomeRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun `account home shows the add and stats actions`() {
        var openedStats = false
        composeRule.setContent {
            GroveTheme {
                AccountHomeScreen(
                    store = JvmFileStore(tmp.root, skipAttachShards = true),
                    onOpenStats = { openedStats = true },
                )
            }
        }

        composeRule.onNodeWithContentDescription("记一笔").assertIsDisplayed()
        composeRule.onNodeWithText("统计").performClick()
        assertEquals(true, openedStats)
    }

    @Test
    fun `top bar exposes four icon tabs and selects accounting`() {
        var selected = -1
        composeRule.setContent {
            GroveTheme {
                FlareInsTopBar(
                    selectedTab = 0,
                    onSelectTab = { selected = it },
                    showBack = false,
                    onBack = {},
                    onSearch = {},
                    onSettings = {},
                )
            }
        }

        composeRule.onNodeWithContentDescription("记账").performClick()

        assertEquals(3, selected)
    }
}
