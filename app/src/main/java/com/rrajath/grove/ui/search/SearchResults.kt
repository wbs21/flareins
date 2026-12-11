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


/* Result list rendering: file/day groups, swipe rows, fenced text
 * matches and result highlighting. Split from SearchScreen for readability. */

@Composable
internal fun GroupedResultsList(
    listState: LazyListState,
    groups: List<SearchFileGroup>,
    matchedTerms: List<String>,
    collapsedFiles: androidx.compose.runtime.snapshots.SnapshotStateMap<String, Boolean>,
    onOpenOutline: (fileName: String) -> Unit,
    actions: ResultRowActions,
) {
    var openRowKey by remember { mutableStateOf<String?>(null) }
    LazyColumn(
        state = listState,
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 12.dp, vertical = 4.dp)
            .testTag("search_results_list"),
    ) {
        groups.forEach { group ->
            val collapsed = collapsedFiles[group.fileName] == true
            stickyHeader(key = "file-${group.fileName}") {
                FileGroupHeader(
                    fileName = group.fileName,
                    count = group.rows.size,
                    isNameMatch = group.hasFileRow,
                    collapsed = collapsed,
                    onToggle = { collapsedFiles[group.fileName] = !collapsed },
                )
            }
            if (group.hasFileRow) {
                // Stays visible even when the group is collapsed: it is the
                // file itself matching, not one of the line matches.
                item(key = "filematch-${group.fileName}", contentType = "filematch") {
                    FileMatchRow(
                        fileName = group.fileName,
                        nameMatch = group.nameMatch,
                        showDivider = group.rows.isNotEmpty() && !collapsed,
                        onOpen = { onOpenOutline(group.fileName) },
                    )
                }
            }
            if (!collapsed) {
                itemsIndexed(
                    group.rows,
                    key = { _, row -> "${group.fileName}-${row.key}" },
                    contentType = { _, row -> if (row is SearchRow.Heading) "heading" else "text" },
                ) { index, row ->
                    if (index > 0) HorizontalDivider(color = MaterialTheme.grove.line)
                    when (row) {
                        // Only a heading can take a TODO state or a date, so only
                        // heading rows get the swipe actions.
                        is SearchRow.Heading -> {
                            val rowKey = "${group.fileName}-${row.key}"
                            ResultSwipeRow(
                                result = row.result,
                                matchedTerms = matchedTerms,
                                actions = actions,
                                isOpen = { openRowKey == rowKey },
                                onOpenChanged = { open ->
                                    if (open) openRowKey = rowKey
                                    else if (openRowKey == rowKey) openRowKey = null
                                },
                            )
                        }
                        // Open the heading (or intro note) directly in Read mode, scrolled
                        // to and highlighting the matched body line.
                        is SearchRow.Text -> TextMatchRow(row.snippet, row.chips, group.fileName, row.lineIndex, matchedTerms) {
                            actions.onOpenTextMatch(NoteRef(group.fileName, row.lineIndex), row.bodyLineIndex)
                        }
                    }
                }
            }
        }
    }
}

/** What a heading result row's tap and swipe cells do, shared by both result layouts. */
internal class ResultRowActions(
    val onOpenNote: (NoteRef) -> Unit,
    val onOpenTextMatch: (NoteRef, Int) -> Unit,
    val onShowInNotebook: (NoteRef) -> Unit,
    val onOpenStatePicker: (SearchResult) -> Unit,
    val onOpenSchedulePicker: (SearchResult) -> Unit,
    val onMarkDone: (SearchResult) -> Unit,
    val onTagClick: (String) -> Unit,
)

/**
 * A heading result wrapped in its swipe actions, Agenda-style. Left-to-right:
 * a long swipe marks an open task done (Orgzly's swipe-to-done); a partial
 * swipe settles open as [Done | State]. On a heading with nothing to complete
 * (no keyword, or already done) State is the only action and fires on
 * release. Right-to-left: a long swipe schedules; a partial swipe shows
 * [Reveal | Schedule] (Reveal opens the heading in its notebook's outline).
 */
@Composable
internal fun ResultSwipeRow(
    result: SearchResult,
    matchedTerms: List<String>,
    actions: ResultRowActions,
    isOpen: () -> Boolean,
    onOpenChanged: (Boolean) -> Unit,
) {
    val c = MaterialTheme.grove
    val ref = NoteRef(result.fileName, result.lineIndex)
    val bookIcon = notebookIcon()
    val canMarkDone = result.keyword != null && !result.isDone
    val forceClose by remember { derivedStateOf { !isOpen() } }
    val state = SwipeAction("⟳", stringResource(R.string.search_swipe_state), c.amber, c.amberSoft) { actions.onOpenStatePicker(result) }
    val done = SwipeAction(label = stringResource(R.string.swipe_done), fg = c.green, bg = c.greenSoft, icon = Icons.Default.Check) {
        actions.onMarkDone(result)
    }
    SwipeCommitRow(
        leftAction = if (canMarkDone) done else state,
        leftSecondaryAction = if (canMarkDone) state else null,
        rightAction = SwipeAction(
            label = stringResource(R.string.search_swipe_schedule),
            fg = c.blue,
            bg = c.blueSoft,
            icon = Icons.Outlined.CalendarMonth,
        ) { actions.onOpenSchedulePicker(result) },
        rightSecondaryAction = SwipeAction(label = stringResource(R.string.swipe_reveal), fg = c.accent, bg = c.accentSoft, icon = bookIcon) {
            actions.onShowInNotebook(ref)
        },
        forceClose = forceClose,
        onOpenChanged = onOpenChanged,
        onTap = { actions.onOpenNote(ref) },
        // Agenda's row radius, so the swipe underlay and flood get rounded ends too.
        shape = RoundedCornerShape(12.dp),
    ) {
        val running = LocalSearchRunningClock.current
        SearchResultRow(
            result, matchedTerms,
            isClocking = running != null && running.fileName == result.fileName && running.lineIndex == result.lineIndex,
            onTagClick = actions.onTagClick,
        )
    }
}

/** The running clock, provided by [SearchScreen] so result rows deep in the list can mark it. */
internal val LocalSearchRunningClock = compositionLocalOf<RunningClock?> { null }

/**
 * The `ad.N` layout: day sections (Overdue first) under the Agenda's
 * [GroupHeader], heading rows only. Headers scroll with the list, as on the
 * Agenda screen. A note can sit in several sections (an event spanning days).
 */
@Composable
internal fun DayResultsList(
    listState: LazyListState,
    days: List<SearchDayGroup>,
    matchedTerms: List<String>,
    actions: ResultRowActions,
) {
    var openRowKey by remember { mutableStateOf<String?>(null) }
    LazyColumn(
        state = listState,
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 12.dp, vertical = 4.dp)
            .testTag("search_results_list"),
    ) {
        days.forEach { day ->
            val rowKeys = dayRowKeys(day)
            item(key = "day-${day.key}", contentType = "dayHeader") {
                Box(Modifier.padding(top = 10.dp)) { GroupHeader(day.label.asString(), day.results.size) }
            }
            itemsIndexed(
                day.results,
                key = { i, _ -> rowKeys[i] },
                contentType = { _, _ -> "heading" },
            ) { index, result ->
                if (index > 0) HorizontalDivider(color = MaterialTheme.grove.line)
                val rowKey = rowKeys[index]
                ResultSwipeRow(
                    result = result,
                    matchedTerms = matchedTerms,
                    actions = actions,
                    isOpen = { openRowKey == rowKey },
                    onOpenChanged = { open ->
                        if (open) openRowKey = rowKey
                        else if (openRowKey == rowKey) openRowKey = null
                    },
                )
            }
        }
    }
}

@Composable
internal fun FileGroupHeader(
    fileName: String,
    count: Int,
    isNameMatch: Boolean,
    collapsed: Boolean,
    onToggle: () -> Unit,
) {
    val c = MaterialTheme.grove
    val angle by animateFloatAsState(if (collapsed) -90f else 0f, label = "groupCaret")
    Row(
        Modifier
            .fillMaxWidth()
            .background(c.bg)
            .clickable(onClick = onToggle)
            .padding(vertical = 9.dp, horizontal = 6.dp),
        // Top, not CenterVertically: the caret sits level with the file name,
        // not between it and the folder/count line.
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            "▾", fontFamily = PlexSans, fontSize = 11.sp, color = c.ink3,
            modifier = Modifier.padding(top = 1.dp).graphicsLayer { rotationZ = angle },
        )
        Spacer(Modifier.width(9.dp))
        // Two lines so a long (e.g. timestamped roam) name wraps on its own line
        // instead of squeezing the count into a one-letter-wide column.
        Column(Modifier.weight(1f)) {
            val folder = fileName.substringBeforeLast('/', missingDelimiterValue = "")
            val label = when {
                count == 0 && isNameMatch -> stringResource(R.string.search_file_match)
                else -> pluralStringResource(R.plurals.search_match_count, count, count)
            }
            Text(
                fileName.substringAfterLast('/'),
                fontFamily = PlexMono, fontWeight = FontWeight.SemiBold, fontSize = 12.5.sp, color = c.ink,
            )
            Text(
                if (folder.isEmpty()) label else "$folder/ · $label",
                fontFamily = PlexSans, fontSize = 11.5.sp, color = c.ink3,
                modifier = Modifier.padding(top = 1.dp),
            )
        }
    }
}

/**
 * The synthetic first row of a group whose notebook *file name* matched the
 * query (see [FilenameMatch]). Tapping it opens that notebook's outline. Shown
 * even when the group is collapsed, and it is the only row when no line inside
 * the file matched.
 */
@Composable
internal fun FileMatchRow(
    fileName: String,
    /** Null when the file matched on a filter (e.g. its `#+filetags:`), not its name. */
    nameMatch: FilenameMatch?,
    showDivider: Boolean,
    onOpen: () -> Unit,
) {
    val c = MaterialTheme.grove
    Column {
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .clickable(onClick = onOpen)
                .padding(start = 16.dp, top = 10.dp, end = 11.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                notebookIcon(),
                contentDescription = null,
                tint = c.accent,
                modifier = Modifier.size(15.dp),
            )
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    highlightedFileName(fileName, nameMatch?.ranges.orEmpty(), c),
                    fontFamily = PlexMono,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 13.sp,
                    color = c.ink,
                )
                Text(
                    stringResource(if (nameMatch != null) R.string.search_notebook_name_match else R.string.search_notebook_level_match),
                    fontFamily = PlexSans,
                    fontSize = 11.5.sp,
                    color = c.ink3,
                    modifier = Modifier.padding(top = 1.dp),
                )
            }
            Spacer(Modifier.width(8.dp))
            Text("›", fontFamily = PlexMono, fontSize = 15.sp, color = c.ink3)
        }
        if (showDivider) HorizontalDivider(color = c.line)
    }
}

/** The base file name with the query-matched offsets emphasised. */
internal fun highlightedFileName(
    fileName: String,
    ranges: List<IntRange>,
    c: com.rrajath.grove.coreui.ui.theme.GroveColors,
): AnnotatedString {
    val base = fileName.substringAfterLast('/')
    return buildAnnotatedString {
        append(base)
        ranges.forEach { range ->
            val start = range.first.coerceIn(0, base.length)
            val end = (range.last + 1).coerceIn(start, base.length)
            if (end > start) {
                addStyle(
                    SpanStyle(color = c.amber, background = c.amberSoft, fontWeight = FontWeight.SemiBold),
                    start, end,
                )
            }
        }
    }
}

internal enum class PillKind { SCHEDULED, DEADLINE, ACTIVE, CLOSED, CREATED }

@Composable
internal fun DatePillText(label: String, overdue: Boolean, kind: PillKind) {
    val c = MaterialTheme.grove
    val (fg, bg) = when {
        // Bare active timestamps are events, never overdue-styled.
        kind == PillKind.ACTIVE -> c.violet to c.violetSoft
        overdue -> c.red to c.redSoft
        kind == PillKind.DEADLINE -> c.amber to c.amberSoft
        else -> c.blue to c.blueSoft
    }
    val icon = when (kind) {
        PillKind.DEADLINE -> Icons.Filled.Flag
        PillKind.ACTIVE -> Icons.Filled.Circle
        else -> Icons.Outlined.CalendarMonth
    }
    Row(
        modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(bg).padding(horizontal = 7.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Icon(
            icon,
            contentDescription = null,
            tint = fg,
            modifier = Modifier.size(if (kind == PillKind.ACTIVE) 7.5.dp else 10.5.dp),
        )
        Text(
            label,
            fontFamily = PlexMono, fontWeight = FontWeight.SemiBold, fontSize = 10.5.sp, color = fg,
        )
    }
}

/**
 * Renders org inline markup (links show their description, not `[[url][desc]]`; rows are
 * themselves clickable so links are styled-only, not independently tappable) and overlays
 * search-term highlighting on top, computed against the already-rendered text so positions
 * stay correct even when link syntax shortens it.
 */
internal fun highlightedOrgText(text: String, terms: List<String>, c: com.rrajath.grove.coreui.ui.theme.GroveColors): AnnotatedString {
    val base = annotateOrgInline(text, c)
    val highlights = Snippets.highlightRanges(base.text, terms)
    if (highlights.isEmpty()) return base
    return buildAnnotatedString {
        append(base)
        highlights.forEach { range ->
            addStyle(searchMatchStyle(c), range.first, (range.last + 1).coerceAtMost(base.text.length))
        }
    }
}

/**
 * A full-text hit: just the matched words with a few words of context (see
 * [com.rrajath.grove.coremodel.search.Snippets.windows]), no title and no swipe actions.
 */
@Composable
internal fun TextMatchRow(
    snippet: String,
    chips: List<PreviewChip>,
    fileName: String,
    lineIndex: Int,
    matchedTerms: List<String>,
    onTap: () -> Unit,
) {
    val c = MaterialTheme.grove
    val highlighted = remember(snippet, matchedTerms, c) { highlightedPlainText(snippet, matchedTerms, c) }
    // 1j: attachment links as preview chips, with matches highlighted inside the label.
    val text = rememberPreviewChipText(highlighted, chips, fileName, lineIndex, TEXT_MATCH_SIZE, matchedTerms)
    Text(
        text.text,
        inlineContent = text.inlineContent,
        fontFamily = PlexSans, fontSize = TEXT_MATCH_SIZE, lineHeight = 1.5.em, color = c.ink2,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onTap)
            .testTag("search_result_row")
            .padding(start = 16.dp, top = 10.dp, end = 11.dp, bottom = 10.dp),
    )
}

/** Text-match row text size; its attachment chips use it too. */
private val TEXT_MATCH_SIZE = 13.5.sp

/** [text] with every occurrence of [terms] in the match highlight. */
internal fun highlightedPlainText(text: String, terms: List<String>, c: com.rrajath.grove.coreui.ui.theme.GroveColors): AnnotatedString =
    highlightMatches(text, terms, c)

@Composable
internal fun SearchResultRow(
    result: SearchResult,
    matchedTerms: List<String>,
    isClocking: Boolean = false,
    onTagClick: (String) -> Unit = {},
) {
    val c = MaterialTheme.grove
    val titleText = remember(result.title, matchedTerms, c) { highlightedOrgText(result.title, matchedTerms, c) }
    // A done-type item's dates are no longer actionable, so they're not worth
    // surfacing in results (unlike the still-open items these pills exist for).
    val showDates = !result.isDone
    val hasMeta = (showDates && (result.scheduledLabel != null || result.deadlineLabel != null || result.activeLabels.isNotEmpty())) ||
        result.tags.isNotEmpty() || result.tagLine.isNotEmpty()
    ResultRowContent(
        keyword = result.keyword,
        isDone = result.isDone,
        priority = result.priority,
        titleText = titleText,
        snippetText = null,
        titleWeight = FontWeight.Normal,
        titleTrailing = if (isClocking) {
            { RunningClockMark(14.dp, c.green, contentDescription = stringResource(R.string.clock_clocked_in)) }
        } else {
            null
        },
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .testTag("search_result_row")
            .padding(start = 16.dp, top = 9.dp, end = 11.dp, bottom = 11.dp),
        metaContent = if (hasMeta) {
            {
                FlowRow(
                    modifier = Modifier.padding(top = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (showDates) {
                        result.deadlineLabel?.let { DatePillText(it, overdue = result.deadlineOverdue, kind = PillKind.DEADLINE) }
                        result.scheduledLabel?.let { DatePillText(it, overdue = false, kind = PillKind.SCHEDULED) }
                        result.activeLabels.forEach { DatePillText(it, overdue = false, kind = PillKind.ACTIVE) }
                    }
                    if (result.tags.isNotEmpty()) {
                        result.tags.forEach { tag ->
                            Text(
                                ":$tag:",
                                fontFamily = PlexMono,
                                fontSize = 11.sp,
                                color = c.synTag,
                                maxLines = 1,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .clickable { onTagClick(tag) }
                                    .padding(horizontal = 2.dp, vertical = 1.dp),
                            )
                        }
                    } else if (result.tagLine.isNotEmpty()) {
                        Text(result.tagLine, fontFamily = PlexMono, fontSize = 11.sp, color = c.synTag)
                    }
                }
            }
        } else null,
    )
}
