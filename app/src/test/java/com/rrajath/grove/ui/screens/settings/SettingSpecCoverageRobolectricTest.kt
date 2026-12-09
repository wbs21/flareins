package com.rrajath.grove.ui.screens.settings

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import com.rrajath.grove.coremodel.settings.GroveSettings
import com.rrajath.grove.testing.TestGroveApplication
import com.rrajath.grove.coreui.ui.theme.GroveTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Every [SettingSpec] must tag a row on the page it names, so Settings search can reveal
 * it and a renamed or moved row can't leave a stale result behind. Settings are chosen so
 * every row hidden behind another setting is disclosed.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = TestGroveApplication::class, qualifiers = "w411dp-h6000dp")
class SettingSpecCoverageRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val settings = GroveSettings(
        remindersEnabled = true,
        morningBriefEnabled = true,
    )

    private fun assertPageTagsItsSpecs(page: SettingsPageId, content: @Composable () -> Unit) {
        composeRule.setContent { GroveTheme { content() } }
        composeRule.waitForIdle()
        val missing = SettingSpecs.all
            .filter { it.page == page && it.kind != SettingKind.PAGE && android.os.Build.VERSION.SDK_INT >= it.minSdk }
            .filter { composeRule.onAllNodesWithTag(it.testTag, useUnmergedTree = true).fetchSemanticsNodes().isEmpty() }
            .map { it.id }
        assertTrue("$page is missing rows for specs: $missing", missing.isEmpty())
    }

    @Test
    fun appearance() = assertPageTagsItsSpecs(SettingsPageId.APPEARANCE) {
        SettingsAppearanceScreen(settings, {}, {}, {}, {}, {}, {})
    }

    @Test
    fun captureTemplates() = assertPageTagsItsSpecs(SettingsPageId.CAPTURE_TEMPLATES) {
        SettingsCaptureTemplatesScreen(settings, {}, {}, {})
    }

    @Test
    fun reminders() = assertPageTagsItsSpecs(SettingsPageId.REMINDERS) {
        SettingsRemindersScreen(settings, {}, {}, {}, {}, {}, {})
    }

    /** Pages with anchored specs are exactly the ones this test renders above. */
    @Test
    fun everyAnchoredPageIsCovered() {
        val covered = setOf(
            SettingsPageId.APPEARANCE, SettingsPageId.CAPTURE_TEMPLATES, SettingsPageId.REMINDERS,
        )
        val anchored = SettingSpecs.all.filter { it.kind != SettingKind.PAGE }.map { it.page }.toSet()
        assertTrue("add a coverage test for ${anchored - covered}", (anchored - covered).isEmpty())
    }
}
