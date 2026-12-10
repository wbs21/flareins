package com.rrajath.grove.coreui.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccountBalanceWallet
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.Checklist
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.rrajath.grove.coreui.R
import com.rrajath.grove.coreui.ui.screens.IconGlyph
import com.rrajath.grove.coreui.ui.theme.grove
import com.rrajath.grove.coreui.ui.util.backArrowGlyph

/**
 * True while the app-level [FlareInsTopBar] is on screen. Screens use it to skip
 * their own back/title bar instead of drawing a second one underneath it.
 */
val LocalFlareInsTopBarVisible = staticCompositionLocalOf { false }

/** Lets the active screen flush/save before the top bar navigates away. */
class FlareInsBackController {
    /**
     * Runs the screen's leave check, then [after] when it succeeds. A failed
     * save leaves the screen in place instead of navigating.
     */
    var handler: (((() -> Unit) -> Unit))? = null
}

val LocalFlareInsBackController = staticCompositionLocalOf<FlareInsBackController?> { null }

/**
 * The one top bar FlareIns keeps at the top of every screen: brand (or back),
 * the four module tabs, and the search action. The brand doubles as the
 * Settings entry. It never leaves its slot, so switching modules or entering a
 * note never moves it.
 */
@Composable
fun FlareInsTopBar(
    selectedTab: Int,
    onSelectTab: (Int) -> Unit,
    showBack: Boolean,
    onBack: () -> Unit,
    onSearch: () -> Unit,
    onSettings: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val c = MaterialTheme.grove
    GroveTopBar(
        modifier = modifier.background(c.bg),
        leading = {
            if (showBack) {
                IconGlyph(backArrowGlyph(), onClick = onBack)
            } else {
                Box(
                    Modifier
                        .padding(start = 6.dp)
                        .size(48.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .clickable(
                            enabled = enabled,
                            role = Role.Button,
                            onClickLabel = stringResource(R.string.nav_settings),
                            onClick = onSettings,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_flareins_mark),
                        contentDescription = stringResource(R.string.app_name),
                        tint = c.ink,
                        modifier = Modifier.size(26.dp),
                    )
                }
            }
        },
        title = {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                SegmentedControl(
                    // Displayed order is Notes, Tasks, Check-ins, Accounting;
                    // the app's indices remain 0 = Tasks, 1 = Notes,
                    // 2 = Check-ins, 3 = Accounting.
                    options = listOf(
                        stringResource(R.string.nav_notes),
                        stringResource(R.string.nav_tasks),
                        stringResource(R.string.nav_checkins),
                        stringResource(R.string.nav_account),
                    ),
                    selectedIndex = when (selectedTab) {
                        0 -> 1
                        1 -> 0
                        else -> selectedTab
                    },
                    onSelect = { index ->
                        if (enabled) {
                            onSelectTab(
                                when (index) {
                                    0 -> 1
                                    1 -> 0
                                    else -> index
                                },
                            )
                        }
                    },
                    optionIcons = listOf(
                        Icons.Outlined.Description,
                        Icons.Outlined.Checklist,
                        Icons.Outlined.CalendarMonth,
                        Icons.Outlined.AccountBalanceWallet,
                    ),
                    iconSize = 20.dp,
                    modifier = Modifier.widthIn(max = 240.dp).fillMaxWidth(),
                )
            }
        },
        actions = {
            if (selectedTab == 0 || selectedTab == 1) {
                IconGlyph(
                    searchIcon(),
                    contentDescription = stringResource(
                        if (selectedTab == 0) R.string.search_tasks else R.string.search_notes,
                    ),
                    onClick = { if (enabled) onSearch() },
                )
            } else {
                // Keep the segmented control in the same place: check-ins and
                // accounting have no search, but the action slot holds its width.
                Box(Modifier.size(44.dp))
            }
        },
    )
}
