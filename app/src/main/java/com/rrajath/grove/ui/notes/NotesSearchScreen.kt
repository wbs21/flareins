package com.rrajath.grove.ui.notes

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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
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
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import com.flareins.engine.Engine
import com.flareins.engine.NoteQuery
import com.flareins.engine.NoteSort
import com.rrajath.grove.R
import com.rrajath.grove.ui.components.GroveModalBottomSheet
import com.rrajath.grove.ui.components.Pill
import com.rrajath.grove.ui.components.searchIcon
import com.rrajath.grove.ui.screens.IconGlyph
import com.rrajath.grove.ui.theme.PlexMono
import com.rrajath.grove.ui.theme.PlexSans
import com.rrajath.grove.ui.theme.grove
import com.rrajath.grove.ui.util.backArrowGlyph
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private data class NoteSearchResult(
    val path: String,
    val title: String,
    val snippet: String,
    val tags: List<String>,
)

private const val QUICK_TAG_COUNT = 10

/** Tags ordered the way the filter bar should offer them: most used first. */
internal fun orderedNoteSearchTags(catalog: List<String>, counts: Map<String, Int>): List<String> =
    catalog.distinct().sortedWith(
        compareByDescending<String> { counts[it] ?: 0 }
            .thenBy { it.lowercase() },
    )

/** A note matches when it carries every selected tag; multiple tags are ANDed. */
internal fun noteMatchesAllSelectedTags(noteTags: List<String>, selected: Set<String>): Boolean =
    selected.all { wanted -> noteTags.any { it.equals(wanted, ignoreCase = true) } }

/** Selected tags stay visible first, then the most-used tags fill the rest of the bar. */
internal fun quickNoteSearchTags(
    ordered: List<String>,
    selected: Set<String>,
    limit: Int = QUICK_TAG_COUNT,
): List<String> {
    val pinned = selected.sorted()
    val remaining = limit - pinned.size
    return pinned + ordered.filterNot { it in selected }.take(remaining.coerceAtLeast(0))
}

/**
 * FlareIns note search: Markdown bodies through the notes engine's FTS index,
 * plus a title/path/tag pass so short queries still find notes. Separate from
 * Bloom's Org search, which stays on the Tasks tab.
 */
@Composable
fun NotesSearchScreen(
    engine: Engine,
    initialQuery: String? = null,
    onBack: () -> Unit,
    onOpenNote: (String) -> Unit,
) {
    val c = MaterialTheme.grove
    val focusManager = LocalFocusManager.current
    val focusRequester = remember { FocusRequester() }
    var query by remember { mutableStateOf(initialQuery.orEmpty()) }
    var results by remember { mutableStateOf<List<NoteSearchResult>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var searched by remember { mutableStateOf(false) }
    var indexReady by remember { mutableStateOf(false) }
    var selectedTags by remember { mutableStateOf<Set<String>>(emptySet()) }
    var tagCatalog by remember { mutableStateOf<List<String>>(emptyList()) }
    var tagCounts by remember { mutableStateOf<Map<String, Int>>(emptyMap()) }
    var tagSheetOpen by remember { mutableStateOf(false) }
    val toggleTag: (String) -> Unit = { tag ->
        selectedTags = if (tag in selectedTags) selectedTags - tag else selectedTags + tag
    }

    LaunchedEffect(Unit) {
        focusRequester.requestFocus()
        withContext(Dispatchers.IO) { runCatching { engine.reconcile() } }
        indexReady = true
    }

    LaunchedEffect(query, indexReady, selectedTags) {
        if (!indexReady) return@LaunchedEffect
        loading = true
        if (query.isNotBlank()) delay(220)
        val text = query.trim()
        val loaded = withContext(Dispatchers.IO) {
            runCatching {
                val notes = engine.queryNotes(NoteQuery(limit = 500, sort = NoteSort.UPDATED))
                val byPath = notes.associateBy { it.path }
                val allowed = notes.filter { note ->
                    noteMatchesAllSelectedTags(note.tags, selectedTags)
                }
                val allowedPaths = allowed.mapTo(HashSet()) { it.path }
                val merged = LinkedHashMap<String, NoteSearchResult>()

                fun titleOf(path: String): String =
                    byPath[path]?.title?.takeIf { it.isNotBlank() }
                        ?: path.substringAfterLast('/').removeSuffix(".md")

                fun add(path: String, snippet: String) {
                    merged[path] = NoteSearchResult(
                        path = path,
                        title = titleOf(path),
                        snippet = snippet,
                        tags = byPath[path]?.tags.orEmpty(),
                    )
                }

                if (text.isEmpty()) {
                    allowed.take(60).forEach { note ->
                        add(
                            note.path,
                            note.preview
                                .lineSequence()
                                .map { it.trim() }
                                .filter { it.isNotEmpty() && it != titleOf(note.path) }
                                .take(2)
                                .joinToString(" "),
                        )
                    }
                } else {
                    // Title/path/tag matches first, so a note named after the
                    // query is not buried under body matches.
                    allowed.asSequence()
                        .filter { note ->
                            note.title?.contains(text, ignoreCase = true) == true ||
                                note.path.contains(text, ignoreCase = true) ||
                                note.tags.any { it.contains(text, ignoreCase = true) }
                        }
                        .take(40)
                        .forEach { note ->
                            add(
                                note.path,
                                note.preview
                                    .lineSequence()
                                    .map { it.trim() }
                                    .filter { it.isNotEmpty() }
                                    .take(2)
                                    .joinToString(" "),
                            )
                        }
                    engine.searchText(text).forEach { hit ->
                        if (hit.path !in allowedPaths || hit.path in merged) return@forEach
                        val note = byPath[hit.path]
                        add(
                            hit.path,
                            hit.snippet
                                .ifBlank { hit.text }
                                .replace('\n', ' ')
                                .trim()
                                .take(220)
                                .ifBlank { note?.preview.orEmpty().take(220) },
                        )
                    }
                }
                Triple(
                    merged.values.take(60),
                    engine.allTags(),
                    notes.flatMap { it.tags }.groupingBy { it }.eachCount(),
                )
            }.getOrNull()
        }
        if (loaded != null) {
            results = loaded.first
            tagCatalog = loaded.second
            tagCounts = loaded.third
        } else {
            results = emptyList()
        }
        loading = false
        searched = true
    }

    val orderedTags = orderedNoteSearchTags(tagCatalog, tagCounts)
    val typed = query.trim()
    val suggestedTags = if (typed.isEmpty()) {
        orderedTags
    } else {
        orderedTags.filter { it.contains(typed, ignoreCase = true) }.ifEmpty { orderedTags }
    }
    val quickTags = quickNoteSearchTags(suggestedTags, selectedTags)

    Column(
        Modifier
            .fillMaxSize()
            .background(c.bg)
            .navigationBarsPadding(),
    ) {
        Text(
            stringResource(R.string.notes_search_title),
            style = MaterialTheme.typography.titleLarge,
            color = c.ink,
            modifier = Modifier.padding(start = 14.dp, top = 6.dp),
        )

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
                onValueChange = { query = it },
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
                            query = ""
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

        if (tagCatalog.isNotEmpty()) {
            NoteTagBar(
                quickTags = quickTags,
                selected = selectedTags,
                onToggle = toggleTag,
                onClear = { selectedTags = emptySet() },
                onMore = { tagSheetOpen = true },
            )
        }

        Box(Modifier.weight(1f).fillMaxWidth()) {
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
                                                .clickable { toggleTag(tag) }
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
                }
            }
        }
    }

    if (tagSheetOpen) {
        NoteTagSheet(
            tags = orderedTags,
            selected = selectedTags,
            onToggle = toggleTag,
            onClear = { selectedTags = emptySet() },
            onDismiss = { tagSheetOpen = false },
        )
    }
}

@Composable
private fun NoteTagBar(
    quickTags: List<String>,
    selected: Set<String>,
    onToggle: (String) -> Unit,
    onClear: () -> Unit,
    onMore: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        TagFilterChip(
            label = stringResource(R.string.notes_search_tags_all),
            selected = selected.isEmpty(),
            onClick = onClear,
        )
        LazyRow(
            Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            items(quickTags, key = { it }) { tag ->
                TagFilterChip(
                    label = "#$tag",
                    selected = tag in selected,
                    onClick = { onToggle(tag) },
                )
            }
        }
        TagFilterChip(
            label = stringResource(R.string.notes_search_tags_more),
            selected = false,
            outlined = true,
            onClick = onMore,
        )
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

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun NoteTagSheet(
    tags: List<String>,
    selected: Set<String>,
    onToggle: (String) -> Unit,
    onClear: () -> Unit,
    onDismiss: () -> Unit,
) {
    val c = MaterialTheme.grove
    var query by remember { mutableStateOf("") }
    val shown = remember(query, tags) {
        val text = query.trim()
        if (text.isEmpty()) tags else tags.filter { it.contains(text, ignoreCase = true) }
    }

    GroveModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = c.surface,
        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
    ) {
        Column(Modifier.fillMaxWidth().imePadding()) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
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
                        .heightIn(max = 420.dp)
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
            Spacer(Modifier.height(24.dp))
        }
    }
}
