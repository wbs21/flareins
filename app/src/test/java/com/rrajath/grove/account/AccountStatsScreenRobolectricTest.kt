package com.rrajath.grove.account

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.rrajath.grove.accountfeature.account.AccountOrg
import com.rrajath.grove.accountfeature.account.AccountRecord
import com.rrajath.grove.accountfeature.account.AccountStatsScreen
import com.rrajath.grove.testing.TestGroveApplication
import com.rrajath.grove.coreui.ui.theme.GroveTheme
import com.rrajath.grove.vault.JvmFileStore
import java.time.LocalDate
import java.time.YearMonth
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
class AccountStatsScreenRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun `stats page shows month total count categories and arrows`() {
        val store = JvmFileStore(tmp.root, skipAttachShards = true)
        val today = LocalDate.now()
        kotlinx.coroutines.runBlocking {
            store.write(
                AccountOrg.FILE_NAME,
                AccountOrg.render(
                    listOf(
                        AccountRecord("a1b2c3d4", today, 314, "早餐"),
                        AccountRecord("e5f6g7h8", today, 800, "交通"),
                    ),
                ),
            )
        }

        composeRule.setContent {
            GroveTheme {
                AccountStatsScreen(store)
            }
        }

        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithText("共 2 笔").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("统计").assertIsDisplayed()
        composeRule.onNodeWithText("月").assertIsDisplayed()
        composeRule.onNodeWithText("年").assertIsDisplayed()
        composeRule.onNodeWithText("总计 11.14 元").assertIsDisplayed()
        composeRule.onNodeWithText("交通").assertIsDisplayed()
        composeRule.onNodeWithText("早餐").assertIsDisplayed()
        composeRule.onNodeWithText(YearMonth.now().toString()).assertIsDisplayed()

        composeRule.onNodeWithContentDescription("上一期").performClick()
        composeRule.onNodeWithText(YearMonth.now().minusMonths(1).toString()).assertIsDisplayed()
    }

    @Test
    fun `stats group by category and ignore notes`() {
        val store = JvmFileStore(tmp.root, skipAttachShards = true)
        val today = LocalDate.now()
        kotlinx.coroutines.runBlocking {
            store.write(
                AccountOrg.FILE_NAME,
                AccountOrg.render(
                    listOf(
                        AccountRecord("a1b2c3d4", today, 314, "早餐", "豆浆"),
                        AccountRecord("e5f6g7h8", today, 500, "早餐", "油条"),
                    ),
                ),
            )
        }

        composeRule.setContent {
            GroveTheme {
                AccountStatsScreen(store)
            }
        }

        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithText("共 2 笔").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("总计 8.14 元").assertIsDisplayed()
        composeRule.onNodeWithText("8.14 元").assertIsDisplayed()
        composeRule.onNodeWithText("早餐").assertIsDisplayed()
    }
}
