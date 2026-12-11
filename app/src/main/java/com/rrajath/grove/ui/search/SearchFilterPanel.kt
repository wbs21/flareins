package com.rrajath.grove.ui.search

import androidx.compose.ui.res.pluralStringResource
import com.rrajath.grove.R
import androidx.annotation.StringRes
import com.rrajath.grove.coreui.ui.util.asString
import com.rrajath.grove.coreui.ui.components.LocalFlareInsTopBarVisible
import com.rrajath.grove.coreui.ui.util.backArrowGlyph
import com.rrajath.grove.coreui.ui.util.uppercaseForUi
import com.rrajath.grove.attachui.ui.attach.PreviewChip
import com.rrajath.grove.attachui.ui.attach.rememberPreviewChipText
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.FlowRowScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckBoxOutlineBlank
import androidx.compose.material.icons.filled.Circle
import androidx.compose.material.icons.filled.EventBusy
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.PriorityHigh
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.material3.AlertDialog
import com.rrajath.grove.coreui.ui.components.GroveDropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.rrajath.grove.coreorg.org.INTRO_LINE_INDEX
import com.rrajath.grove.coreorg.org.PlanningKind
import com.rrajath.grove.search.QuickStartOverrides
import com.rrajath.grove.search.SavedSearch
import com.rrajath.grove.coremodel.search.Snippets
import com.rrajath.grove.coreui.ui.components.CustomDateRangePicker
import com.rrajath.grove.coreui.ui.components.GroveUndoSnackbar
import com.rrajath.grove.coreui.ui.components.Pill
import com.rrajath.grove.orgeditorui.ui.components.PlanningDatesScreen
import com.rrajath.grove.coreui.ui.components.StatePickerSheet
import com.rrajath.grove.coreui.ui.components.SwipeAction
import com.rrajath.grove.coreui.ui.components.SwipeCommitRow
import com.rrajath.grove.coreui.ui.components.annotateOrgInline
import com.rrajath.grove.coreui.ui.components.ResultRowContent
import com.rrajath.grove.coreui.ui.components.ScrollJumpButtons
import com.rrajath.grove.agendafeature.ui.agenda.GroupHeader
import com.rrajath.grove.coreui.ui.components.notebookIcon
import com.rrajath.grove.coreui.ui.components.searchIcon
import com.rrajath.grove.coreui.ui.screens.IconGlyph
import com.rrajath.grove.coreui.ui.theme.PlexMono
import com.rrajath.grove.coreui.ui.theme.PlexSans
import com.rrajath.grove.coreui.ui.theme.grove
import com.rrajath.grove.taskeditor.ui.vault.NoteRef
import com.rrajath.grove.coreorg.org.LocalDates
import java.time.LocalDate
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.text.style.TextOverflow
import com.rrajath.grove.coreui.ui.components.FlyUpPositionProvider
import com.rrajath.grove.coreorg.clock.RunningClock
import com.rrajath.grove.coreui.ui.components.clock.RunningClockMark
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.geometry.Offset
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.ExperimentalLayoutApi


/* Filter panel UI: tri-state facet chips, date presets and the
 * notebook/state/tag typeahead. Split from SearchScreen to keep the screen
 * file focused on layout and scroll behaviour. */

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FilterPanel(
    filters: SearchFilters,
    catalog: SearchCatalog,
    resultCount: Int,
    onToggleTag: (String) -> Unit,
    onToggleState: (String) -> Unit,
    onTogglePriority: (String) -> Unit,
    onSetScheduled: (DatePreset) -> Unit,
    onSetScheduledRange: (LocalDate, LocalDate) -> Unit,
    onSetDeadline: (DatePreset) -> Unit,
    onSetDeadlineRange: (LocalDate, LocalDate) -> Unit,
    onSetActive: (DatePreset) -> Unit,
    onSetActiveRange: (LocalDate, LocalDate) -> Unit,
    onSetClosed: (DatePreset) -> Unit,
    onSetClosedRange: (LocalDate, LocalDate) -> Unit,
    onSetCreated: (DatePreset) -> Unit,
    onSetCreatedRange: (LocalDate, LocalDate) -> Unit,
    onToggleNotebook: (String) -> Unit,
    onClearNotebooks: () -> Unit,
    onClear: () -> Unit,
    onDismiss: () -> Unit,
) {
    val c = MaterialTheme.grove
    var rangeTarget by remember { mutableStateOf<PillKind?>(null) }
    // Hundreds of tags/notebooks would otherwise flood the sheet: each section
    // starts at 10 and grows by 10 per "Load more" tap; reset whenever the
    // panel is freshly opened since it's recomposed from scratch each time.
    var visibleNotebooks by remember(catalog.notebooks) { mutableIntStateOf(minOf(10, catalog.notebooks.size)) }
    var visibleTags by remember(catalog.tags) { mutableIntStateOf(minOf(10, catalog.tags.size)) }
    // Past TYPEAHEAD_THRESHOLD a section swaps its chip list for a type-to-pick
    // field. Chips picked that way stick for this sheet session even once tapped
    // back to neutral, so a filter can be re-applied without retyping it.
    val notebookTypeahead = useFacetTypeahead(catalog.notebooks.size)
    val tagTypeahead = useFacetTypeahead(catalog.tags.size)
    val pickedNotebooks = remember {
        mutableStateListOf<String>().apply { addAll((filters.notebooks + filters.excludedNotebooks).sorted()) }
    }
    val pickedTags = remember {
        mutableStateListOf<String>().apply { addAll((filters.tags + filters.excludedTags).sorted()) }
    }
    com.rrajath.grove.coreui.ui.components.GroveModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = c.surface,
        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
    ) {
        Column(Modifier.fillMaxWidth()) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.search_filters_title), fontFamily = PlexSans, fontWeight = FontWeight.SemiBold, fontSize = 16.5.sp, color = c.ink)
                    Text(
                        if (filters.activeCount > 0) {
                            pluralStringResource(R.plurals.search_filters_active_count, filters.activeCount, filters.activeCount)
                        } else {
                            stringResource(R.string.search_filters_none_active)
                        },
                        fontFamily = PlexSans, fontSize = 11.5.sp, color = c.ink2,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
                if (filters.activeCount > 0) {
                    Text(
                        stringResource(R.string.search_filters_reset),
                        fontFamily = PlexSans, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = c.ink2,
                        modifier = Modifier
                            .clip(RoundedCornerShape(9.dp))
                            .clickable(onClick = onClear)
                            .padding(horizontal = 11.dp, vertical = 8.dp),
                    )
                }
            }
            HorizontalDivider(color = c.line, modifier = Modifier.padding(top = 8.dp))

            Column(
                Modifier
                    .weight(1f, fill = false)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp),
            ) {
                if (notebookTypeahead) FilterSection(stringResource(R.string.search_filters_section_notebook), negatable = true) {
                    val shown = shownFacetChips(pickedNotebooks, filters.notebooks + filters.excludedNotebooks)
                    FacetTypeaheadField(
                        hint = stringResource(R.string.search_filter_notebook_hint),
                        pool = catalog.notebooks,
                        exclude = shown.toSet(),
                        display = { it },
                        testTag = "filter_notebook_field",
                    ) { nb ->
                        if (nb !in pickedNotebooks) pickedNotebooks += nb
                        onToggleNotebook(nb)
                    }
                    PanelChip(stringResource(R.string.search_filters_all_notebooks), filters.notebooks.isEmpty() && filters.excludedNotebooks.isEmpty()) {
                        onClearNotebooks()
                    }
                    shown.forEach { nb ->
                        val st = facetState(nb, filters.notebooks, filters.excludedNotebooks)
                        PanelChip(nb, included = st == FacetState.INCLUDED, excluded = st == FacetState.EXCLUDED) {
                            if (nb !in pickedNotebooks) pickedNotebooks += nb
                            onToggleNotebook(nb)
                        }
                    }
                } else FilterSection(stringResource(R.string.search_filters_section_notebook), negatable = true) {
                    PanelChip(stringResource(R.string.search_filters_all_notebooks), filters.notebooks.isEmpty() && filters.excludedNotebooks.isEmpty()) {
                        onClearNotebooks()
                    }
                    catalog.notebooks.take(visibleNotebooks).forEach { nb ->
                        val st = facetState(nb, filters.notebooks, filters.excludedNotebooks)
                        PanelChip(nb, included = st == FacetState.INCLUDED, excluded = st == FacetState.EXCLUDED) {
                            onToggleNotebook(nb)
                        }
                    }
                    if (visibleNotebooks < catalog.notebooks.size) {
                        LoadMoreChip(catalog.notebooks.size - visibleNotebooks) {
                            visibleNotebooks = minOf(visibleNotebooks + 10, catalog.notebooks.size)
                        }
                    }
                }
                if (tagTypeahead) {
                    FilterSection(stringResource(R.string.search_filters_section_tags), negatable = true) {
                        val shown = shownFacetChips(pickedTags, filters.tags + filters.excludedTags)
                        FacetTypeaheadField(
                            hint = stringResource(R.string.search_filter_tag_hint),
                            pool = catalog.tags,
                            exclude = shown.toSet(),
                            display = { ":$it:" },
                            testTag = "filter_tag_field",
                        ) { tag ->
                            if (tag !in pickedTags) pickedTags += tag
                            onToggleTag(tag)
                        }
                        shown.forEach { tag ->
                            val st = facetState(tag, filters.tags, filters.excludedTags)
                            PanelChip(":$tag:", included = st == FacetState.INCLUDED, excluded = st == FacetState.EXCLUDED) {
                                if (tag !in pickedTags) pickedTags += tag
                                onToggleTag(tag)
                            }
                        }
                    }
                } else if (catalog.tags.isNotEmpty()) {
                    FilterSection(stringResource(R.string.search_filters_section_tags), negatable = true) {
                        catalog.tags.take(visibleTags).forEach { tag ->
                            val st = facetState(tag, filters.tags, filters.excludedTags)
                            PanelChip(":$tag:", included = st == FacetState.INCLUDED, excluded = st == FacetState.EXCLUDED) {
                                onToggleTag(tag)
                            }
                        }
                        if (visibleTags < catalog.tags.size) {
                            LoadMoreChip(catalog.tags.size - visibleTags) {
                                visibleTags = minOf(visibleTags + 10, catalog.tags.size)
                            }
                        }
                    }
                }
                if (catalog.states.isNotEmpty()) {
                    FilterSection(stringResource(R.string.search_filters_section_state), negatable = true) {
                        catalog.states.forEach { st ->
                            val label = if (st == NO_STATE) stringResource(R.string.search_filters_no_state) else st
                            val chipState = facetState(st, filters.states, filters.excludedStates)
                            PanelChip(label, included = chipState == FacetState.INCLUDED, excluded = chipState == FacetState.EXCLUDED) {
                                onToggleState(st)
                            }
                        }
                    }
                }
                FilterSection(stringResource(R.string.search_filters_section_scheduled)) {
                    DatePreset.entries.filter { it != DatePreset.ANY && it != DatePreset.CUSTOM }.forEach { preset ->
                        PanelChip(stringResource(preset.labelRes), filters.scheduled == preset) { onSetScheduled(preset) }
                    }
                    PanelChip(customRangeLabel(filters.scheduledRange), filters.scheduled == DatePreset.CUSTOM) {
                        if (filters.scheduled == DatePreset.CUSTOM) onSetScheduled(DatePreset.CUSTOM)
                        else rangeTarget = PillKind.SCHEDULED
                    }
                }
                FilterSection(stringResource(R.string.search_filters_section_deadline)) {
                    DatePreset.entries.filter { it != DatePreset.ANY && it != DatePreset.CUSTOM }.forEach { preset ->
                        PanelChip(stringResource(preset.labelRes), filters.deadline == preset) { onSetDeadline(preset) }
                    }
                    PanelChip(customRangeLabel(filters.deadlineRange), filters.deadline == DatePreset.CUSTOM) {
                        if (filters.deadline == DatePreset.CUSTOM) onSetDeadline(DatePreset.CUSTOM)
                        else rangeTarget = PillKind.DEADLINE
                    }
                }
                FilterSection(stringResource(R.string.search_filters_section_active)) {
                    DatePreset.entries.filter { it != DatePreset.ANY && it != DatePreset.CUSTOM }.forEach { preset ->
                        PanelChip(stringResource(preset.labelRes), filters.active == preset) { onSetActive(preset) }
                    }
                    PanelChip(customRangeLabel(filters.activeRange), filters.active == DatePreset.CUSTOM) {
                        if (filters.active == DatePreset.CUSTOM) onSetActive(DatePreset.CUSTOM)
                        else rangeTarget = PillKind.ACTIVE
                    }
                }
                FilterSection(stringResource(R.string.search_filters_section_closed)) {
                    DatePreset.entries.filter { it != DatePreset.ANY && it != DatePreset.CUSTOM }.forEach { preset ->
                        PanelChip(stringResource(preset.labelRes), filters.closed == preset) { onSetClosed(preset) }
                    }
                    PanelChip(customRangeLabel(filters.closedRange), filters.closed == DatePreset.CUSTOM) {
                        if (filters.closed == DatePreset.CUSTOM) onSetClosed(DatePreset.CUSTOM)
                        else rangeTarget = PillKind.CLOSED
                    }
                }
                FilterSection(stringResource(R.string.search_filters_section_created)) {
                    DatePreset.entries.filter { it != DatePreset.ANY && it != DatePreset.CUSTOM }.forEach { preset ->
                        PanelChip(stringResource(preset.labelRes), filters.created == preset) { onSetCreated(preset) }
                    }
                    PanelChip(customRangeLabel(filters.createdRange), filters.created == DatePreset.CUSTOM) {
                        if (filters.created == DatePreset.CUSTOM) onSetCreated(DatePreset.CUSTOM)
                        else rangeTarget = PillKind.CREATED
                    }
                }
                FilterSection(stringResource(R.string.search_filters_section_priority), negatable = true) {
                    listOf("A", "B", "C").forEach { p ->
                        val st = facetState(p, filters.priorities, filters.excludedPriorities)
                        PanelChip("[#$p]", included = st == FacetState.INCLUDED, excluded = st == FacetState.EXCLUDED) {
                            onTogglePriority(p)
                        }
                    }
                }
                Spacer(Modifier.height(4.dp))
            }

            Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp)) {
                Box(
                    Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(13.dp))
                        .background(c.accent)
                        .clickable(onClick = onDismiss)
                        .padding(vertical = 13.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        if (resultCount > 0) pluralStringResource(R.plurals.search_filters_show_results, resultCount, resultCount) else stringResource(R.string.search_filters_no_matches),
                        fontFamily = PlexSans, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = c.accentInk,
                    )
                }
            }
        }
    }

    rangeTarget?.let { target ->
        val current = when (target) {
            PillKind.SCHEDULED -> filters.scheduledRange
            PillKind.DEADLINE -> filters.deadlineRange
            PillKind.ACTIVE -> filters.activeRange
            PillKind.CLOSED -> filters.closedRange
            PillKind.CREATED -> filters.createdRange
        }
        CustomDateRangePicker(
            initialStart = current?.start,
            initialEnd = current?.end,
            onDismiss = { rangeTarget = null },
            onConfirm = { start, end ->
                when (target) {
                    PillKind.SCHEDULED -> onSetScheduledRange(start, end)
                    PillKind.DEADLINE -> onSetDeadlineRange(start, end)
                    PillKind.ACTIVE -> onSetActiveRange(start, end)
                    PillKind.CLOSED -> onSetClosedRange(start, end)
                    PillKind.CREATED -> onSetCreatedRange(start, end)
                }
                rangeTarget = null
            },
        )
    }
}

@Composable
internal fun customRangeLabel(range: DateRange?): String {
    if (range == null) return stringResource(R.string.search_filters_custom_range)
    val fmt = LocalDates.formatter("dMMM", "d MMM")
    return stringResource(R.string.search_filters_range_format, range.start.format(fmt), range.end.format(fmt))
}

/** [negatable] sections show a hint next to the label that tapping a chip a
 *  second time excludes it, since those are the only facets whose chips cycle
 *  through [FacetState.EXCLUDED] (see [cycleFacet]) rather than just toggling. */
@Composable
internal fun FilterSection(label: String, negatable: Boolean = false, content: @Composable FlowRowScope.() -> Unit) {
    val c = MaterialTheme.grove
    Column(Modifier.padding(top = 14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                label.uppercase(),
                fontFamily = PlexSans, fontSize = 11.sp, letterSpacing = 0.07.em, color = c.ink3,
            )
            if (negatable) {
                Spacer(Modifier.width(6.dp))
                Text(
                    stringResource(R.string.search_filters_tap_again_to_exclude),
                    fontFamily = PlexSans, fontSize = 10.5.sp, color = c.ink3,
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            content()
        }
        HorizontalDivider(color = c.line, modifier = Modifier.padding(top = 14.dp))
    }
}

/** [excluded] renders a NOT-styled chip (see [FacetState.EXCLUDED]); date
 *  presets and other non-tri-state chips just pass [included]. */
@Composable
internal fun PanelChip(label: String, included: Boolean, excluded: Boolean = false, onClick: () -> Unit) {
    val c = MaterialTheme.grove
    val bg = when {
        included -> c.accent
        excluded -> c.redSoft
        else -> c.surface
    }
    val border = when {
        included -> Color.Transparent
        excluded -> c.red
        else -> c.line
    }
    val fg = when {
        included -> c.accentInk
        excluded -> c.red
        else -> c.ink2
    }
    Box(
        Modifier
            .clip(RoundedCornerShape(9.dp))
            .background(bg)
            .border(1.dp, border, RoundedCornerShape(9.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
    ) {
        Text(
            if (excluded) "¬ $label" else label,
            fontFamily = PlexSans, fontWeight = FontWeight.SemiBold, fontSize = 12.5.sp,
            color = fg,
        )
    }
}

/**
 * Typeahead field for a filter section too big to list (see [useFacetTypeahead]),
 * taking a full FlowRow line, with [hint] shown inside it while empty. Typing opens a
 * fly-up list of [facetSuggestions] above the field (never over it, and clear of
 * the IME below); picking one calls [onPick] and clears the field so the next
 * pick can follow. IME Done picks the top suggestion.
 */
@Composable
internal fun FacetTypeaheadField(
    hint: String,
    pool: List<String>,
    exclude: Set<String>,
    display: (String) -> String,
    testTag: String,
    onPick: (String) -> Unit,
) {
    val c = MaterialTheme.grove
    var query by remember { mutableStateOf("") }
    var focused by remember { mutableStateOf(false) }
    // Separate from focus: the non-focusable popup sees taps on the IME (another
    // window) as outside touches and dismisses itself, so each keystroke must
    // reopen it or the list vanishes after the first character.
    var menuOpen by remember { mutableStateOf(false) }
    var fieldWidthPx by remember { mutableIntStateOf(0) }
    val suggestions = remember(query, pool, exclude) { facetSuggestions(pool, query, exclude) }
    fun pick(name: String) {
        onPick(name)
        query = ""
    }
    Box(Modifier.fillMaxWidth().onSizeChanged { fieldWidthPx = it.width }) {
        Row(
            Modifier
                .fillMaxWidth()
                .height(36.dp)
                .clip(RoundedCornerShape(9.dp))
                .background(c.surface)
                .border(1.dp, if (focused) c.accent else c.line, RoundedCornerShape(9.dp))
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BasicTextField(
                value = query,
                onValueChange = { query = it; menuOpen = true },
                singleLine = true,
                textStyle = TextStyle(fontFamily = PlexSans, fontSize = 13.5.sp, color = c.ink),
                cursorBrush = SolidColor(c.accent),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { suggestions.firstOrNull()?.let(::pick) }),
                decorationBox = { inner ->
                    Box(contentAlignment = Alignment.CenterStart) {
                        if (query.isEmpty()) {
                            Text(
                                hint,
                                fontFamily = PlexSans, fontSize = 13.5.sp, color = c.ink3,
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                        }
                        inner()
                    }
                },
                modifier = Modifier
                    .weight(1f)
                    .onFocusChanged { focused = it.isFocused; menuOpen = it.isFocused }
                    .testTag(testTag),
            )
            if (query.isNotEmpty()) {
                Text(
                    "×", fontFamily = PlexMono, fontSize = 15.sp, color = c.ink3,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable { query = "" }
                        .padding(4.dp),
                )
            }
        }
        if (focused && menuOpen && suggestions.isNotEmpty()) {
            val density = LocalDensity.current
            val gapPx = with(density) { 6.dp.roundToPx() }
            Popup(
                popupPositionProvider = remember(gapPx) { FlyUpPositionProvider(gapPx) },
                onDismissRequest = { menuOpen = false },
                // Non-focusable so typed characters keep reaching the field.
                properties = PopupProperties(focusable = false),
            ) {
                Column(
                    Modifier
                        .width(with(density) { fieldWidthPx.toDp() })
                        .clip(RoundedCornerShape(12.dp))
                        .background(c.surface2)
                        .border(1.dp, c.line, RoundedCornerShape(12.dp))
                        .heightIn(max = 240.dp)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 4.dp, vertical = 6.dp),
                ) {
                    suggestions.forEach { name ->
                        Text(
                            display(name),
                            fontFamily = PlexSans, fontSize = 13.sp, color = c.ink,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { pick(name) }
                                .padding(horizontal = 8.dp, vertical = 9.dp)
                                .testTag("${testTag}_suggestion"),
                        )
                    }
                }
            }
        }
    }
}

