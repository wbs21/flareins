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

private val OPERATOR_CHIPS = listOf(
    "t.TAG", "i.STATE", "s.PERIOD", "d.PERIOD", "a.PERIOD", "c.PERIOD", "cr.PERIOD", "b.NOTEBOOK", "p.PRIORITY",
    "id.ID",
)


/** Full-text + faceted search, results grouped by file (design spec §9
 *  "Search B: panel"). Finding a specific note; for upcoming/overdue browsing
 *  see the dedicated Agenda screen. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SearchScreen(
    initialQuery: String?,
    onBack: () -> Unit,
    onOpenNote: (NoteRef) -> Unit,
    /** A body/intro text match row: open that note in Read mode and reveal [bodyLineIndex]. */
    onOpenTextMatch: (NoteRef, bodyLineIndex: Int) -> Unit = { ref, _ -> onOpenNote(ref) },
    /** A result whose notebook file name matched the query: open that notebook's outline. */
    onOpenOutline: (fileName: String) -> Unit = {},
    /** A heading row's "Reveal" swipe cell: its notebook's outline, scrolled to it. */
    onShowInNotebook: (NoteRef) -> Unit = {},
    /**
     * Notebook to pin the search to on entry (the Outline's search action passes
     * the file you were reading). The pin is an ordinary notebook filter from
     * there on: the Filters sheet can point it at another file or widen it back
     * to all notebooks, and the mirrored `b.` token in the search field follows.
     */
    initialNotebook: String? = null,
    /** The vault's running clock, so its heading's result row shows a static mark. */
    runningClock: RunningClock? = null,
    viewModel: SearchViewModel = viewModel(factory = SearchViewModel.Factory),
) {
    val c = MaterialTheme.grove
    val globalBar = LocalFlareInsTopBarVisible.current
    val state by viewModel.state.collectAsStateWithLifecycle()
    val savedSearches by viewModel.savedSearches.collectAsStateWithLifecycle()
    val keywords by viewModel.keywords.collectAsStateWithLifecycle()
    val snack by viewModel.snack.collectAsStateWithLifecycle()
    var advancedOpen by remember { mutableStateOf(false) }
    var filterPanelOpen by remember { mutableStateOf(false) }
    var saveDialogOpen by remember { mutableStateOf(false) }
    var statePickerFor by remember { mutableStateOf<SearchResult?>(null) }
    var schedulePickerFor by remember { mutableStateOf<SearchResult?>(null) }
    val focusRequester = remember { FocusRequester() }
    var fieldFocused by remember { mutableStateOf(false) }
    val focusManager = LocalFocusManager.current
    // Scrolling the results or hiding the keyboard ends "typing mode": the
    // field gives up focus, which hides the scope row (the meta row still
    // names any selected scope).
    val clearFocusOnScroll = remember(focusManager) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput && available.y != 0f) focusManager.clearFocus()
                return Offset.Zero
            }
        }
    }
    val imeVisible = WindowInsets.isImeVisible
    var imeWasVisible by remember { mutableStateOf(false) }
    LaunchedEffect(imeVisible) {
        if (imeWasVisible && !imeVisible) focusManager.clearFocus()
        imeWasVisible = imeVisible
    }
    val listState = rememberLazyListState()
    val collapsedFiles = remember { mutableStateMapOf<String, Boolean>() }

    // TextFieldValue (not the plain-String overload) so a programmatic change
    // (an operator chip tap or a Filters-panel selection mirroring into the
    // field) can place the cursor at the end instead of Compose's default of
    // resetting it to the start. Typed input keeps whatever selection the IME
    // reports; only changes that didn't originate from this field's own
    // onValueChange move the cursor.
    var fieldValue by remember { mutableStateOf(TextFieldValue(state.query)) }
    LaunchedEffect(state.query) {
        if (state.query != fieldValue.text) {
            fieldValue = TextFieldValue(state.query, selection = TextRange(state.query.length))
        }
    }

    // Restart the results at the top whenever a *query edit* produces a new
    // result set. Keying on the results (not the query) is deliberate: the query
    // updates on the keystroke but results land ~300ms later on the debounce, so
    // a query-keyed reset would scroll the stale list and the fresh one would
    // still inherit the old offset. Guarding on the query means a background
    // re-run (a sync finishing mid-search) doesn't yank the user off their spot.
    var lastScrolledQuery by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(state.groups, state.days) {
        if (state.query != lastScrolledQuery) {
            listState.scrollToItem(0)
            lastScrolledQuery = state.query
        }
    }

    LaunchedEffect(initialQuery) {
        if (!initialQuery.isNullOrBlank()) viewModel.submit(initialQuery)
        else focusRequester.requestFocus()
    }
    LaunchedEffect(initialNotebook) {
        if (!initialNotebook.isNullOrBlank()) viewModel.pinNotebook(initialNotebook)
    }

    // First back press (system gesture or the in-screen arrow) clears back to the
    // blank quick-start view rather than leaving the screen; only a blank state
    // pops the nav stack straight to the previous screen.
    val handleBack = { if (!state.isBlank) viewModel.resetToBlank() else onBack() }
    BackHandler(enabled = !state.isBlank, onBack = { viewModel.resetToBlank() })

    CompositionLocalProvider(LocalSearchRunningClock provides runningClock) {
    Scaffold(
        containerColor = c.bg,
        contentWindowInsets = if (globalBar) WindowInsets(0, 0, 0, 0) else ScaffoldDefaults.contentWindowInsets,
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            // Search field row
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (!globalBar) {
                    IconGlyph(backArrowGlyph(), onClick = handleBack)
                }
                Row(
                    Modifier
                        .weight(1f)
                        .height(42.dp)
                        .clip(RoundedCornerShape(13.dp))
                        .background(c.surface)
                        .border(1.dp, c.line, RoundedCornerShape(13.dp))
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(searchIcon(), contentDescription = null, tint = c.ink3, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(8.dp))
                    BasicTextField(
                        value = fieldValue,
                        onValueChange = { new ->
                            fieldValue = new
                            viewModel.onQueryChange(new.text)
                        },
                        singleLine = true,
                        textStyle = TextStyle(fontFamily = PlexSans, fontSize = 15.sp, color = c.ink),
                        cursorBrush = SolidColor(c.accent),
                        modifier = Modifier
                            .weight(1f)
                            .focusRequester(focusRequester)
                            .onFocusChanged { fieldFocused = it.isFocused }
                            .testTag("search_field"),
                    )
                    if (state.query.isNotEmpty()) {
                        Text(
                            "×", fontFamily = PlexMono, fontSize = 15.sp, color = c.ink3,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .clickable { viewModel.onQueryChange("") }
                                .padding(4.dp),
                        )
                    }
                }
                if (state.query.isNotBlank()) {
                    Box {
                        IconGlyph("☆", onClick = { saveDialogOpen = true })
                        if (saveDialogOpen) {
                            SaveSearchDropdown(
                                savedSearches = savedSearches,
                                onDismiss = { saveDialogOpen = false },
                                onSaveOrOverwrite = viewModel::saveOrOverwriteSearch,
                            )
                        }
                    }
                }
            }

            if (fieldFocused) {
                SearchScopeRow(scopes = state.scopes, onToggle = viewModel::toggleScope)
            }

            // Meta row: result count on the left (hidden until there's an active
            // query/filter to count), Advanced toggle on the right.
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (!state.isBlank) {
                    val summary = stringResource(
                        R.string.search_result_summary,
                        pluralStringResource(R.plurals.search_result_count, state.resultCount, state.resultCount),
                        pluralStringResource(R.plurals.search_notebook_count, state.notebookCount, state.notebookCount),
                    )
                    val scopeName = scopeSummary(state.scopes)
                    Text(
                        if (scopeName == null) summary
                        else stringResource(R.string.search_result_summary_with_scope, summary, scopeName),
                        fontFamily = PlexSans, fontSize = 12.sp, color = c.ink2,
                        modifier = Modifier.weight(1f),
                    )
                } else {
                    Spacer(Modifier.weight(1f))
                }
                AdvancedToggle(active = advancedOpen, onClick = { advancedOpen = !advancedOpen })
            }

            if (advancedOpen) {
                AdvancedPanel(onChipTap = { op ->
                    viewModel.onQueryChange((state.query.trim() + " " + op.substringBefore('.') + ".").trim())
                })
            }

            val rowActions = ResultRowActions(
                onOpenNote = onOpenNote,
                onOpenTextMatch = onOpenTextMatch,
                onShowInNotebook = onShowInNotebook,
                onOpenStatePicker = { statePickerFor = it },
                onOpenSchedulePicker = { schedulePickerFor = it },
                onMarkDone = { viewModel.markDone(it.fileName, it.lineIndex, it.title) },
                onTagClick = viewModel::addTagFilter,
            )
            Box(Modifier.weight(1f).fillMaxWidth().nestedScroll(clearFocusOnScroll)) {
                when {
                    state.isBlank -> BlankState(
                        quickCounts = state.quickCounts,
                        activeStates = state.activeStates,
                        savedSearches = savedSearches,
                        onQuick = viewModel::applyQuickFilter,
                        onQuickQuery = viewModel::applyQuickQuery,
                        onSavedTap = viewModel::submit,
                        onRenameSaved = viewModel::renameSavedSearch,
                        onDeleteSaved = viewModel::deleteSavedSearch,
                    )
                    state.days?.isEmpty() ?: state.groups.isEmpty() ->
                        NoResultsState(onOpenFilters = { filterPanelOpen = true })
                    state.days != null -> DayResultsList(
                        listState = listState,
                        days = state.days!!,
                        matchedTerms = state.matchedTerms,
                        actions = rowActions,
                    )
                    else -> GroupedResultsList(
                        listState = listState,
                        groups = state.groups,
                        matchedTerms = state.matchedTerms,
                        collapsedFiles = collapsedFiles,
                        onOpenOutline = onOpenOutline,
                        actions = rowActions,
                    )
                }
                ScrollJumpButtons(
                    listState = listState,
                    modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
                )
                GroveUndoSnackbar(
                    snack = snack,
                    onUndo = viewModel::undo,
                    modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 16.dp),
                )
            }

            FiltersBar(
                activeCount = state.filters.activeCount,
                includedTags = state.filters.tags,
                excludedTags = state.filters.excludedTags,
                onRemoveTag = viewModel::removeTagFilter,
                onClick = { filterPanelOpen = true },
            )
        }
    }
    }

    if (filterPanelOpen) {
        FilterPanel(
            filters = state.filters,
            catalog = state.catalog,
            resultCount = state.resultCount,
            onToggleTag = viewModel::toggleTag,
            onToggleState = viewModel::toggleState,
            onTogglePriority = viewModel::togglePriority,
            onSetScheduled = viewModel::setScheduledPreset,
            onSetScheduledRange = viewModel::setScheduledRange,
            onSetDeadline = viewModel::setDeadlinePreset,
            onSetDeadlineRange = viewModel::setDeadlineRange,
            onSetActive = viewModel::setActivePreset,
            onSetActiveRange = viewModel::setActiveRange,
            onSetClosed = viewModel::setClosedPreset,
            onSetClosedRange = viewModel::setClosedRange,
            onSetCreated = viewModel::setCreatedPreset,
            onSetCreatedRange = viewModel::setCreatedRange,
            onToggleNotebook = viewModel::toggleNotebook,
            onClearNotebooks = viewModel::clearNotebooks,
            onClear = viewModel::clearFilters,
            onDismiss = { filterPanelOpen = false },
        )
    }

    statePickerFor?.let { result ->
        StatePickerSheet(
            title = result.title,
            keywords = keywords,
            current = result.keyword,
            onPick = { keyword ->
                viewModel.setState(result.fileName, result.lineIndex, result.title, keyword)
                statePickerFor = null
            },
            onDismiss = { statePickerFor = null },
        )
    }

    schedulePickerFor?.let { result ->
        PlanningDatesScreen(
            title = result.title,
            scheduled = result.scheduledTs,
            deadline = result.deadlineTs,
            active = result.activeTs,
            focus = PlanningKind.SCHEDULED,
            onDismiss = { schedulePickerFor = null },
            onConfirm = { sched, dead, active ->
                viewModel.setPlanningDates(result.fileName, result.lineIndex, result.title, sched, dead, active)
                schedulePickerFor = null
            },
        )
    }
}

/** One entry in the star button's dropdown: a saved search, or a Quick Start card ([quickStartId] set). */
private data class SaveTarget(val name: String, val quickStartId: String? = null)

/**
 * Star button's searchable dropdown: types continuously filter the combined
 * list of saved searches and quick-start card labels; picking one asks to
 * overwrite it, typing a name not in the list saves it as new. A Quick Start
 * card is overwritten by its id, so its translated label never has to match.
 */
@Composable
private fun SaveSearchDropdown(
    savedSearches: List<SavedSearch>,
    onDismiss: () -> Unit,
    onSaveOrOverwrite: (name: String, quickStartId: String?) -> Unit,
) {
    val c = MaterialTheme.grove
    var typed by remember { mutableStateOf("") }
    var confirmTarget by remember { mutableStateOf<SaveTarget?>(null) }
    val cardTargets = QuickStarts.Card.entries.map { SaveTarget(stringResource(it.labelRes), it.id) }
    val allTargets = remember(savedSearches, cardTargets) {
        val saved = savedSearches.filterNot { it.id in QuickStartOverrides.ids }.map { SaveTarget(it.name) }
        (cardTargets + saved).distinctBy { it.name.lowercase() }
    }
    val filtered = remember(typed, allTargets) {
        if (typed.isBlank()) allTargets else allTargets.filter { it.name.contains(typed, ignoreCase = true) }
    }
    val exactMatch = allTargets.any { it.name.equals(typed, ignoreCase = true) }

    GroveDropdownMenu(expanded = true, onDismissRequest = onDismiss) {
        Column(Modifier.width(230.dp).padding(horizontal = 12.dp, vertical = 6.dp)) {
            OutlinedTextField(
                value = typed,
                onValueChange = { typed = it },
                singleLine = true,
                placeholder = { Text(stringResource(R.string.search_save_name_hint), fontFamily = PlexSans, color = c.ink3, fontSize = 13.sp) },
                textStyle = TextStyle(fontFamily = PlexSans, fontSize = 13.sp, color = c.ink),
                modifier = Modifier.fillMaxWidth(),
            )
            if (typed.isNotBlank() && !exactMatch) {
                Spacer(Modifier.height(4.dp))
                Text(
                    stringResource(R.string.search_save_as, typed),
                    fontFamily = PlexSans, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = c.accent,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { onSaveOrOverwrite(typed, null); onDismiss() }
                        .padding(horizontal = 8.dp, vertical = 9.dp),
                )
            }
            if (filtered.isNotEmpty()) {
                Spacer(Modifier.height(4.dp))
                HorizontalDivider(color = c.line)
                filtered.forEach { target ->
                    Text(
                        target.name,
                        fontFamily = PlexSans, fontSize = 13.sp, color = c.ink,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { confirmTarget = target }
                            .padding(horizontal = 8.dp, vertical = 9.dp),
                    )
                }
            }
        }
    }

    confirmTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { confirmTarget = null },
            containerColor = c.surface,
            title = { Text(stringResource(R.string.search_overwrite_title, target.name), fontFamily = PlexSans, fontWeight = FontWeight.SemiBold, color = c.ink) },
            text = {
                Text(
                    stringResource(R.string.search_overwrite_body),
                    fontFamily = PlexSans, fontSize = 13.sp, color = c.ink2,
                )
            },
            confirmButton = {
                TextButton(onClick = { onSaveOrOverwrite(target.name, target.quickStartId); confirmTarget = null; onDismiss() }) {
                    Text(stringResource(R.string.search_overwrite_confirm), color = c.accent, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmTarget = null }) { Text(stringResource(R.string.action_cancel), color = c.ink2) }
            },
        )
    }
}

@Composable
private fun AdvancedToggle(active: Boolean, onClick: () -> Unit) {
    val c = MaterialTheme.grove
    Box(
        Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(if (active) c.accent else c.surface2)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp),
    ) {
        Text(
            "⚑ " + stringResource(R.string.search_advanced),
            fontFamily = PlexSans, fontWeight = FontWeight.SemiBold, fontSize = 12.sp,
            color = if (active) c.accentInk else c.ink2,
        )
    }
}

/** One line per operator, shown from the (i) button (see [AdvancedPanel]). */
private class OperatorHelp(
    /** Query syntax, shown as typed; null when the token itself has words to translate ([tokenRes]). */
    val token: String?,
    @StringRes val desc: Int,
    @StringRes val tokenRes: Int? = null,
)

// i18n-begin: operator tokens are query syntax
private val OPERATOR_LEGEND = listOf(
    OperatorHelp(null, R.string.search_op_and, tokenRes = R.string.search_op_and_token),
    OperatorHelp("OR", R.string.search_op_or),
    OperatorHelp("( … )", R.string.search_op_group),
    OperatorHelp(". prefix", R.string.search_op_not),
    OperatorHelp("\"…\"", R.string.search_op_quote),
    OperatorHelp("o.PROP", R.string.search_op_sort),
    OperatorHelp("t.TAG / tn.TAG", R.string.search_op_tag),
    OperatorHelp("i.STATE", R.string.search_op_state),
    OperatorHelp("it.TYPE", R.string.search_op_state_type),
    OperatorHelp("b.NOTEBOOK", R.string.search_op_notebook),
    OperatorHelp("id.PREFIX", R.string.search_op_id),
    OperatorHelp("p. / ps.", R.string.search_op_priority),
    OperatorHelp("s./d./cr.DAY", R.string.search_op_day),
    OperatorHelp("c./e.DAY", R.string.search_op_closed_event),
    OperatorHelp("X.OP.DAY", R.string.search_op_compare),
    OperatorHelp("now / Nh", R.string.search_op_moment),
    OperatorHelp("overdue / none", R.string.search_op_overdue_none),
)
// i18n-end

@Composable
private fun AdvancedPanel(onChipTap: (String) -> Unit) {
    val c = MaterialTheme.grove
    var legendOpen by remember { mutableStateOf(false) }
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 6.dp)
            .clip(RoundedCornerShape(13.dp))
            .background(c.surface)
            .border(1.dp, c.line, RoundedCornerShape(13.dp))
            .padding(13.dp),
    ) {
        // The header is exactly the label's height, its line box trimmed to the
        // glyphs, so the card's 13dp top inset reads the same as the 13dp under
        // the chips. The ⓘ button is taller (13sp + 4dp padding): it lays out
        // as zero-height and overhangs the row, centred on the label, instead
        // of pushing the label down.
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.search_operators), fontFamily = PlexSans, fontWeight = FontWeight.SemiBold,
                fontSize = 11.5.sp, lineHeight = 11.5.sp, color = c.ink2,
                style = TextStyle(
                    lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.Both),
                ),
                modifier = Modifier.weight(1f),
            )
            Box(
                Modifier.layout { measurable, constraints ->
                    val placeable = measurable.measure(constraints)
                    layout(placeable.width, 0) { placeable.place(0, -placeable.height / 2) }
                },
            ) {
                Text(
                    "ⓘ", fontFamily = PlexMono, fontSize = 13.sp, color = c.ink3,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable { legendOpen = true }
                        .padding(4.dp),
                )
                GroveDropdownMenu(expanded = legendOpen, onDismissRequest = { legendOpen = false }) {
                    Column(Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) {
                        OPERATOR_LEGEND.forEach { op ->
                            val token = op.token ?: stringResource(op.tokenRes!!)
                            val desc = stringResource(op.desc)
                            Text(
                                buildAnnotatedString {
                                    withStyle(SpanStyle(fontFamily = PlexMono, fontWeight = FontWeight.SemiBold, color = c.ink)) {
                                        append(token)
                                    }
                                    withStyle(SpanStyle(fontFamily = PlexSans, color = c.ink2)) {
                                        append("  $desc")
                                    }
                                },
                                fontSize = 12.sp,
                                modifier = Modifier.padding(vertical = 3.dp),
                            )
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OPERATOR_CHIPS.forEach { OpChip(it, onChipTap) }
        }
    }
}

@Composable
private fun OpChip(label: String, onTap: (String) -> Unit) {
    val c = MaterialTheme.grove
    Box(
        Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(c.surface2)
            .clickable { onTap(label) }
            .padding(horizontal = 8.dp, vertical = 3.dp),
    ) {
        Text(label, fontFamily = PlexMono, fontSize = 11.sp, color = c.ink2)
    }
}

@Composable
private fun FiltersBar(
    activeCount: Int,
    includedTags: Set<String>,
    excludedTags: Set<String>,
    onRemoveTag: (String) -> Unit,
    onClick: () -> Unit,
) {
    val c = MaterialTheme.grove
    Column {
        if (includedTags.isNotEmpty() || excludedTags.isNotEmpty()) {
            LazyRow(
                Modifier
                    .fillMaxWidth()
                    .background(c.surface)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(7.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                items(includedTags.sorted(), key = { "included-$it" }) { tag ->
                    ActiveTagChip(tag = tag, excluded = false, onRemove = { onRemoveTag(tag) })
                }
                items(excludedTags.sorted(), key = { "excluded-$it" }) { tag ->
                    ActiveTagChip(tag = tag, excluded = true, onRemove = { onRemoveTag(tag) })
                }
            }
        }
        HorizontalDivider(color = c.line)
        Row(Modifier.fillMaxWidth().background(c.surface).padding(horizontal = 12.dp, vertical = 10.dp)) {
            Row(
                Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(13.dp))
                    .background(c.accent)
                    .clickable(onClick = onClick)
                    .padding(vertical = 13.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Default.FilterList, contentDescription = null, tint = c.accentInk, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(9.dp))
                Text(stringResource(R.string.search_filters_title), fontFamily = PlexSans, fontWeight = FontWeight.SemiBold, fontSize = 14.5.sp, color = c.accentInk)
                if (activeCount > 0) {
                    Spacer(Modifier.width(8.dp))
                    Box(
                        Modifier
                            .defaultMinSize(minWidth = 19.dp, minHeight = 19.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(c.accentInk)
                            .padding(horizontal = 5.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("$activeCount", fontFamily = PlexMono, fontWeight = FontWeight.Bold, fontSize = 11.sp, color = c.accent)
                    }
                }
            }
        }
    }
}

@Composable
private fun ActiveTagChip(tag: String, excluded: Boolean, onRemove: () -> Unit) {
    val c = MaterialTheme.grove
    val fg = if (excluded) c.red else c.accent
    val bg = if (excluded) c.redSoft else c.accentSoft
    Row(
        Modifier
            .clip(RoundedCornerShape(9.dp))
            .background(bg)
            .clickable(onClick = onRemove)
            .padding(horizontal = 9.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Text(
            (if (excluded) "¬ " else "") + ":$tag:",
            fontFamily = PlexMono,
            fontSize = 11.5.sp,
            color = fg,
            maxLines = 1,
        )
        Text(
            "×",
            fontFamily = PlexSans,
            fontWeight = FontWeight.Bold,
            fontSize = 13.sp,
            color = fg,
        )
    }
}

@Composable
private fun NoResultsState(onOpenFilters: () -> Unit) {
    val c = MaterialTheme.grove
    Column(
        Modifier
            .fillMaxSize()
            .padding(horizontal = 24.dp, vertical = 52.dp)
            .testTag("search_empty"),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(stringResource(R.string.search_no_results_title), fontFamily = PlexSans, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = c.ink)
        Text(
            stringResource(R.string.search_no_results_body),
            fontFamily = PlexSans, fontSize = 12.5.sp, color = c.ink2, textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 7.dp),
        )
        Box(
            Modifier
                .padding(top = 16.dp)
                .clip(RoundedCornerShape(11.dp))
                .background(c.surface2)
                .clickable(onClick = onOpenFilters)
                .padding(horizontal = 17.dp, vertical = 10.dp),
        ) {
            Text(stringResource(R.string.search_open_filters), fontFamily = PlexSans, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = c.ink)
        }
    }
}

private data class QuickCard(
    val icon: ImageVector,
    val label: String,
    val meta: String,
    val fg: Color,
    val bg: Color,
    val onClick: () -> Unit,
)

@Composable
private fun BlankState(
    quickCounts: QuickCounts,
    activeStates: List<String>,
    savedSearches: List<SavedSearch>,
    onQuick: (SearchFilters) -> Unit,
    onQuickQuery: (String) -> Unit,
    onSavedTap: (String) -> Unit,
    onRenameSaved: (id: String, name: String) -> Unit,
    onDeleteSaved: (id: String) -> Unit,
) {
    val c = MaterialTheme.grove
    // A card whose id has been overwritten (star button, save dropdown) runs its
    // saved query text via onQuickQuery instead of its built-in search, so
    // "overwrite" changes what the card itself searches for. A built-in that is
    // a filter preset goes through onQuick so the Filters chips light up. See
    // [QuickStarts] (shared with the Agenda widget) and [QuickStartOverrides].
    fun open(card: QuickStarts.Card) {
        val override = QuickStarts.overrideQuery(card, savedSearches)
        val filters = QuickStarts.builtInFilters(card, activeStates)
        when {
            override != null -> onQuickQuery(override)
            filters != null -> onQuick(filters)
            else -> onQuickQuery(QuickStarts.builtInQuery(card, activeStates))
        }
    }
    val cards = listOf(
        QuickCard(
            Icons.Filled.PriorityHigh, stringResource(QuickStarts.Card.OVERDUE.labelRes),
            pluralStringResource(R.plurals.search_quick_overdue_meta, quickCounts.overdue, quickCounts.overdue), c.red, c.redSoft,
        ) { open(QuickStarts.Card.OVERDUE) },
        QuickCard(
            Icons.Filled.Schedule, stringResource(QuickStarts.Card.TODAY.labelRes),
            pluralStringResource(R.plurals.search_quick_today_meta, quickCounts.today, quickCounts.today), c.amber, c.amberSoft,
        ) { open(QuickStarts.Card.TODAY) },
        QuickCard(
            Icons.Filled.CheckBoxOutlineBlank, stringResource(QuickStarts.Card.OPEN_TASKS.labelRes),
            pluralStringResource(R.plurals.search_quick_open_meta, quickCounts.openTasks, quickCounts.openTasks),
            c.blue, c.blueSoft,
        ) { open(QuickStarts.Card.OPEN_TASKS) },
        QuickCard(
            Icons.Filled.EventBusy, stringResource(QuickStarts.Card.UNSCHEDULED.labelRes),
            pluralStringResource(R.plurals.search_quick_unscheduled_meta, quickCounts.unscheduled, quickCounts.unscheduled),
            c.synTag, c.accentSoft,
        ) { open(QuickStarts.Card.UNSCHEDULED) },
    )
    // Override rows are surfaced only through their Quick Start card above, not
    // as a second entry in the list below.
    val listedSavedSearches = remember(savedSearches) { savedSearches.filterNot { it.id in QuickStartOverrides.ids } }
    var menuTarget by remember { mutableStateOf<SavedSearch?>(null) }
    var renameTarget by remember { mutableStateOf<SavedSearch?>(null) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 4.dp)) {
        Text(
            stringResource(R.string.search_section_quick_start).uppercaseForUi(),
            fontFamily = PlexSans, fontWeight = FontWeight.SemiBold, fontSize = 11.sp, letterSpacing = 0.07.em, color = c.ink3,
            modifier = Modifier.padding(top = 4.dp, bottom = 10.dp),
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            QuickCardView(cards[0], Modifier.weight(1f))
            QuickCardView(cards[1], Modifier.weight(1f))
        }
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            QuickCardView(cards[2], Modifier.weight(1f))
            QuickCardView(cards[3], Modifier.weight(1f))
        }

        if (listedSavedSearches.isNotEmpty()) {
            Text(
                stringResource(R.string.search_section_saved).uppercaseForUi(),
                fontFamily = PlexSans, fontWeight = FontWeight.SemiBold, fontSize = 11.sp, letterSpacing = 0.07.em, color = c.ink3,
                modifier = Modifier.padding(top = 18.dp, bottom = 6.dp),
            )
            listedSavedSearches.forEach { saved ->
                Box {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .combinedClickable(
                                onClick = { onSavedTap(saved.query) },
                                onLongClick = { menuTarget = saved },
                            )
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        // Top, not CenterVertically: centering against the whole two-line
                        // Column (title + query) sinks the star between the lines instead of
                        // level with the title.
                        verticalAlignment = Alignment.Top,
                    ) {
                        Text("★", fontFamily = PlexSans, fontSize = 14.sp, color = c.accent)
                        Spacer(Modifier.width(11.dp))
                        Column(Modifier.weight(1f)) {
                            Text(saved.name, fontFamily = PlexSans, fontWeight = FontWeight.Medium, fontSize = 14.sp, color = c.ink)
                            Text(
                                saved.query, fontFamily = PlexMono, fontSize = 11.sp, color = c.ink3,
                                modifier = Modifier.padding(top = 2.dp),
                            )
                        }
                    }
                    GroveDropdownMenu(
                        expanded = menuTarget?.id == saved.id,
                        onDismissRequest = { menuTarget = null },
                    ) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.action_rename), fontFamily = PlexSans, color = c.ink) },
                            onClick = { menuTarget = null; renameTarget = saved },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.action_delete), fontFamily = PlexSans, color = c.red) },
                            onClick = { menuTarget = null; onDeleteSaved(saved.id) },
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(16.dp))
    }

    renameTarget?.let { target ->
        var name by remember(target.id) { mutableStateOf(target.name) }
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            containerColor = c.surface,
            title = {
                Text(stringResource(R.string.search_rename_title), fontFamily = PlexSans, fontWeight = FontWeight.SemiBold, color = c.ink)
            },
            text = {
                OutlinedTextField(
                    value = name, onValueChange = { name = it },
                    singleLine = true,
                    placeholder = { Text(stringResource(R.string.search_rename_hint), fontFamily = PlexSans, color = c.ink3) },
                    textStyle = TextStyle(fontFamily = PlexSans, color = c.ink),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onRenameSaved(target.id, name)
                        renameTarget = null
                    },
                    enabled = name.isNotBlank(),
                ) { Text(stringResource(R.string.action_rename), color = c.accent, fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = {
                TextButton(onClick = { renameTarget = null }) { Text(stringResource(R.string.action_cancel), color = c.ink2) }
            },
        )
    }
}

@Composable
private fun QuickCardView(card: QuickCard, modifier: Modifier = Modifier) {
    val c = MaterialTheme.grove
    Column(
        modifier
            .clip(RoundedCornerShape(14.dp))
            .background(c.surface)
            .border(1.dp, c.line, RoundedCornerShape(14.dp))
            .clickable(onClick = card.onClick)
            .padding(horizontal = 13.dp, vertical = 12.dp),
    ) {
        Box(
            Modifier.size(30.dp).clip(RoundedCornerShape(9.dp)).background(card.bg),
            contentAlignment = Alignment.Center,
        ) {
            Icon(card.icon, contentDescription = null, tint = card.fg, modifier = Modifier.size(16.dp))
        }
        Text(
            card.label, fontFamily = PlexSans, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = c.ink,
            modifier = Modifier.padding(top = 10.dp),
        )
        Text(card.meta, fontFamily = PlexSans, fontSize = 11.5.sp, color = c.ink2, modifier = Modifier.padding(top = 3.dp))
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun LoadMoreChip(remaining: Int, onClick: () -> Unit) {
    val c = MaterialTheme.grove
    Box(
        Modifier
            .clip(RoundedCornerShape(9.dp))
            .background(c.surface2)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
    ) {
        Text(
            minOf(10, remaining).let { pluralStringResource(R.plurals.search_filters_load_more, it, it) },
            fontFamily = PlexSans, fontWeight = FontWeight.SemiBold, fontSize = 12.5.sp, color = c.ink2,
        )
    }
}

/**
 * Stable LazyColumn keys for [day]'s rows: `day-file@line`, so a row keeps its
 * item state (swipe offset) when an earlier row comes or goes. A heading can
 * be on one day twice (its planned date plus an event, or two events), so a
 * repeat gets `#n` for its nth occurrence.
 */
internal fun dayRowKeys(day: SearchDayGroup): List<String> {
    val seen = HashMap<String, Int>()
    return day.results.map { r ->
        val base = "${day.key}-${r.fileName}@${r.lineIndex}"
        val n = seen.merge(base, 1, Int::plus)!! - 1
        if (n == 0) base else "$base#$n"
    }
}
