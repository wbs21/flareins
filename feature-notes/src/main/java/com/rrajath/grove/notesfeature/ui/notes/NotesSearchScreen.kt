package com.rrajath.grove.notesfeature.ui.notes

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.flareins.engine.Engine
import com.rrajath.grove.coremodel.AppDispatchers
import com.rrajath.grove.notesfeature.R
import com.rrajath.grove.coreui.ui.components.Pill
import com.rrajath.grove.coreui.ui.components.searchIcon
import com.rrajath.grove.coreui.ui.screens.IconGlyph
import com.rrajath.grove.coreui.ui.theme.PlexMono
import com.rrajath.grove.coreui.ui.theme.PlexSans
import com.rrajath.grove.coreui.ui.theme.grove
import com.rrajath.grove.coreui.ui.util.backArrowGlyph

/**
 * FlareIns note search: Markdown bodies through the notes engine's FTS index,
 * plus a title/path/tag pass so short queries still find notes. Separate from
 * FlareIns' Org search, which stays on the Tasks tab.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NotesSearchScreen(
    engine: Engine,
    initialQuery: String? = null,
    onBack: () -> Unit,
    onOpenNote: (String) -> Unit,
    dispatchers: AppDispatchers = AppDispatchers(),
    viewModel: NotesSearchViewModel = viewModel(
        factory = NotesSearchViewModel.factory(engine, dispatchers, initialQuery.orEmpty()),
    ),
) {
    val c = MaterialTheme.grove
    val focusManager = LocalFocusManager.current
    val focusRequester = remember { FocusRequester() }
    var tagPanelOpen by remember { mutableStateOf(false) }
    val state by viewModel.state.collectAsStateWithLifecycle()
    val query = state.query
    val results = state.results
    val loading = state.loading
    val searched = state.searched
    val selectedTags = state.selectedTags
    val tagCatalog = state.tagCatalog
    val tagCounts = state.tagCounts
    val hasMore = state.hasMore
    val failed = state.failed
    val refreshing by viewModel.refreshing.collectAsStateWithLifecycle()

    LaunchedEffect(Unit) {
        // First entry starts ready to type; returning from a result keeps the
        // keyboard closed so the preserved results stay visible. Refresh on
        // return too, so a note deleted or renamed from the reader disappears.
        if (viewModel.consumeInitialFocus() && state.query.isBlank()) focusRequester.requestFocus()
        viewModel.refresh()
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        viewModel.refresh()
    }

    val orderedTags = orderedNoteSearchTags(tagCatalog, tagCounts)

    Box(
        Modifier
            .fillMaxSize()
            .background(c.bg)
            .navigationBarsPadding(),
    ) {
        Column(Modifier.fillMaxSize()) {
            Row(
                Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stringResource(R.string.notes_search_title),
                    style = MaterialTheme.typography.titleLarge,
                    color = c.ink,
                    modifier = Modifier.weight(1f),
                )
                if (tagCatalog.isNotEmpty()) {
                    Pill(
                        text = stringResource(R.string.notes_search_tags_button),
                        fg = if (selectedTags.isNotEmpty()) c.accentInk else c.ink2,
                        bg = if (selectedTags.isNotEmpty()) c.accent else c.surface2,
                        onClick = {
                            focusManager.clearFocus()
                            tagPanelOpen = true
                        },
                        maxLines = 1,
                        modifier = Modifier.padding(start = 12.dp),
                    )
                }
            }

            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 8.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(c.surface2)
                    .padding(horizontal = 12.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    searchIcon(),
                    contentDescription = null,
                    tint = c.ink3,
                    modifier = Modifier.size(16.dp),
                )
                BasicTextField(
                    value = query,
                    onValueChange = viewModel::onQueryChange,
                    singleLine = true,
                    textStyle = androidx.compose.ui.text.TextStyle(
                        fontFamily = PlexSans,
                        fontSize = 14.sp,
                        color = c.ink,
                    ),
                    cursorBrush = SolidColor(c.accent),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    modifier = Modifier
                        .weight(1f)
                        .padding(start = 8.dp)
                        .focusRequester(focusRequester),
                    decorationBox = { inner ->
                        if (query.isEmpty()) {
                            Text(
                                stringResource(R.string.notes_search_hint),
                                fontFamily = PlexSans,
                                fontSize = 14.sp,
                                color = c.ink3,
                            )
                        }
                        inner()
                    },
                )
                if (query.isNotEmpty()) {
                    Icon(
                        Icons.Default.Close,
                        contentDescription = null,
                        tint = c.ink3,
                        modifier = Modifier
                            .size(18.dp)
                            .clickable {
                                viewModel.onQueryChange("")
                                focusRequester.requestFocus()
                            },
                    )
                } else if (loading) {
                    CircularProgressIndicator(
                        color = c.accent,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }

            PullToRefreshBox(
                isRefreshing = refreshing,
                onRefresh = { viewModel.pullRefresh() },
                modifier = Modifier.weight(1f).fillMaxWidth(),
            ) {
                Box(Modifier.fillMaxSize()) {
                when {
                    loading && results.isEmpty() -> CircularProgressIndicator(
                        color = c.accent,
                        modifier = Modifier.align(Alignment.Center).size(24.dp),
                    )
                    !searched -> Text(
                        stringResource(R.string.notes_search_start),
                        fontFamily = PlexSans,
                        fontSize = 13.sp,
                        color = c.ink3,
                        modifier = Modifier.align(Alignment.Center),
                    )
                    failed -> Column(
                        Modifier.align(Alignment.Center),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            stringResource(R.string.notes_search_failed),
                            fontFamily = PlexSans,
                            fontSize = 13.sp,
                            color = c.ink3,
                        )
                        TextButton(onClick = { viewModel.retry() }) {
                            Text(
                                stringResource(R.string.notes_load_more_retry),
                                fontFamily = PlexSans,
                                fontSize = 13.sp,
                                color = c.accent,
                            )
                        }
                    }
                    results.isEmpty() -> Text(
                        stringResource(R.string.notes_search_empty),
                        fontFamily = PlexSans,
                        fontSize = 13.sp,
                        color = c.ink3,
                        modifier = Modifier.align(Alignment.Center),
                    )
                    else -> LazyColumn(Modifier.fillMaxSize()) {
                        items(results, key = { it.path }) { result ->
                            Column(
                                Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        focusManager.clearFocus()
                                        onOpenNote(result.path)
                                    }
                                    .padding(horizontal = 16.dp, vertical = 12.dp),
                            ) {
                                Text(
                                    result.title,
                                    fontFamily = PlexSans,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 16.sp,
                                    color = c.ink,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (result.snippet.isNotBlank()) {
                                    Text(
                                        result.snippet,
                                        fontFamily = PlexSans,
                                        fontSize = 12.5.sp,
                                        color = c.ink2,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.padding(top = 3.dp),
                                    )
                                }
                                Text(
                                    result.path,
                                    fontFamily = PlexMono,
                                    fontSize = 10.sp,
                                    color = c.ink3,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(top = 5.dp),
                                )
                                if (result.tags.isNotEmpty()) {
                                    Row(
                                        Modifier.padding(top = 3.dp),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        result.tags.take(4).forEach { tag ->
                                            Text(
                                                "#$tag",
                                                fontFamily = PlexSans,
                                                fontWeight = FontWeight.SemiBold,
                                                fontSize = 10.5.sp,
                                                color = c.accent,
                                                maxLines = 1,
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(6.dp))
                                                    .clickable { viewModel.toggleTag(tag) }
                                                    .padding(horizontal = 2.dp, vertical = 2.dp),
                                            )
                                        }
                                        if (result.tags.size > 4) {
                                            Text(
                                                "+${result.tags.size - 4}",
                                                fontFamily = PlexSans,
                                                fontSize = 10.5.sp,
                                                color = c.ink3,
                                                modifier = Modifier.padding(vertical = 2.dp),
                                            )
                                        }
                                    }
                                }
                            }
                            Box(Modifier.fillMaxWidth().padding(start = 16.dp).size(1.dp).background(c.line))
                        }
                        if (hasMore) {
                            item(key = "notes-search-load-more") {
                                LaunchedEffect(results.size) {
                                    viewModel.showMore()
                                }
                                Box(
                                    Modifier.fillMaxWidth().padding(vertical = 16.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    CircularProgressIndicator(
                                        color = c.accent,
                                        strokeWidth = 2.dp,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }
                        }
                    }
                }
                }
            }
        }

        if (tagPanelOpen) {
            Box(
                Modifier
                    .matchParentSize()
                    .background(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.32f))
                    .clickable { tagPanelOpen = false },
            )
            NoteTagPanel(
                modifier = Modifier.align(Alignment.TopCenter),
                tags = orderedTags,
                selected = selectedTags,
                onToggle = viewModel::toggleTag,
                onClear = viewModel::clearTags,
                onDismiss = { tagPanelOpen = false },
            )
        }
    }
}

@Composable
private fun TagFilterChip(
    label: String,
    selected: Boolean,
    outlined: Boolean = false,
    onClick: () -> Unit,
) {
    val c = MaterialTheme.grove
    Pill(
        text = label,
        fg = if (selected) c.accentInk else c.ink2,
        bg = if (selected) c.accent else c.surface2,
        modifier = Modifier.widthIn(max = 180.dp),
        outline = outlined && !selected,
        onClick = onClick,
        maxLines = 1,
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NoteTagPanel(
    tags: List<String>,
    selected: Set<String>,
    onToggle: (String) -> Unit,
    onClear: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = MaterialTheme.grove
    var query by remember { mutableStateOf("") }
    val shown = remember(query, tags) {
        val text = query.trim()
        if (text.isEmpty()) tags else tags.filter { it.contains(text, ignoreCase = true) }
    }

    Column(
        modifier
            .fillMaxWidth()
            .heightIn(max = 500.dp)
            .clip(RoundedCornerShape(bottomStart = 20.dp, bottomEnd = 20.dp))
            .background(c.surface),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(R.string.notes_search_tags_title),
                fontFamily = PlexSans,
                fontWeight = FontWeight.SemiBold,
                fontSize = 16.5.sp,
                color = c.ink,
                modifier = Modifier.weight(1f),
            )
            if (selected.isNotEmpty()) {
                Text(
                    stringResource(R.string.notes_search_tags_reset),
                    fontFamily = PlexSans,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 13.sp,
                    color = c.ink2,
                    modifier = Modifier
                        .clip(RoundedCornerShape(9.dp))
                        .clickable(onClick = onClear)
                        .padding(horizontal = 11.dp, vertical = 8.dp),
                )
            }
            Text(
                "×",
                fontFamily = PlexSans,
                fontWeight = FontWeight.Bold,
                fontSize = 20.sp,
                color = c.ink2,
                modifier = Modifier
                    .clip(RoundedCornerShape(9.dp))
                    .clickable(onClick = onDismiss)
                    .padding(horizontal = 10.dp, vertical = 5.dp),
            )
        }

        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(c.surface2)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                searchIcon(),
                contentDescription = null,
                tint = c.ink3,
                modifier = Modifier.size(16.dp),
            )
            BasicTextField(
                value = query,
                onValueChange = { query = it },
                singleLine = true,
                textStyle = androidx.compose.ui.text.TextStyle(
                    fontFamily = PlexSans,
                    fontSize = 14.sp,
                    color = c.ink,
                ),
                cursorBrush = SolidColor(c.accent),
                modifier = Modifier.weight(1f).padding(start = 8.dp),
                decorationBox = { inner ->
                    if (query.isEmpty()) {
                        Text(
                            stringResource(R.string.notes_search_tags_hint),
                            fontFamily = PlexSans,
                            fontSize = 14.sp,
                            color = c.ink3,
                        )
                    }
                    inner()
                },
            )
        }

        if (shown.isEmpty()) {
            Text(
                stringResource(R.string.notes_search_tags_none),
                fontFamily = PlexSans,
                fontSize = 13.sp,
                color = c.ink3,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 20.dp),
            )
        } else {
            FlowRow(
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = 300.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                shown.forEach { tag ->
                    TagFilterChip(
                        label = "#$tag",
                        selected = tag in selected,
                        onClick = { onToggle(tag) },
                    )
                }
            }
        }
        Spacer(Modifier.height(20.dp))
    }
}
