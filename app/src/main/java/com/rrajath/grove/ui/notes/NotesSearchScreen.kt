package com.rrajath.grove.ui.notes

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.CircularProgressIndicator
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
import com.rrajath.grove.ui.components.GroveTopBar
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
)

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

    LaunchedEffect(Unit) {
        focusRequester.requestFocus()
        withContext(Dispatchers.IO) { runCatching { engine.reconcile() } }
        indexReady = true
    }

    LaunchedEffect(query, indexReady) {
        if (!indexReady) return@LaunchedEffect
        loading = true
        if (query.isNotBlank()) delay(220)
        val text = query.trim()
        val loaded = withContext(Dispatchers.IO) {
            runCatching {
                val notes = engine.queryNotes(NoteQuery(limit = 500, sort = NoteSort.UPDATED))
                val byPath = notes.associateBy { it.path }
                val merged = LinkedHashMap<String, NoteSearchResult>()

                fun titleOf(path: String): String =
                    byPath[path]?.title?.takeIf { it.isNotBlank() }
                        ?: path.substringAfterLast('/').removeSuffix(".md")

                if (text.isEmpty()) {
                    notes.take(60).forEach { note ->
                        merged[note.path] = NoteSearchResult(
                            path = note.path,
                            title = titleOf(note.path),
                            snippet = note.preview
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
                    notes.asSequence()
                        .filter { note ->
                            note.title?.contains(text, ignoreCase = true) == true ||
                                note.path.contains(text, ignoreCase = true) ||
                                note.tags.any { it.contains(text, ignoreCase = true) }
                        }
                        .take(40)
                        .forEach { note ->
                            merged[note.path] = NoteSearchResult(
                                path = note.path,
                                title = titleOf(note.path),
                                snippet = note.preview
                                    .lineSequence()
                                    .map { it.trim() }
                                    .filter { it.isNotEmpty() }
                                    .take(2)
                                    .joinToString(" "),
                            )
                        }
                    engine.searchText(text).forEach { hit ->
                        if (hit.path in merged) return@forEach
                        val note = byPath[hit.path]
                        merged[hit.path] = NoteSearchResult(
                            path = hit.path,
                            title = titleOf(hit.path),
                            snippet = hit.snippet
                                .ifBlank { hit.text }
                                .replace('\n', ' ')
                                .trim()
                                .take(220)
                                .ifBlank { note?.preview.orEmpty().take(220) },
                        )
                    }
                }
                merged.values.take(60)
            }.getOrDefault(emptyList())
        }
        results = loaded
        loading = false
        searched = true
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(c.bg)
            .navigationBarsPadding(),
    ) {
        GroveTopBar(
            leading = { IconGlyph(backArrowGlyph(), onClick = onBack) },
            title = {
                Text(
                    stringResource(R.string.notes_search_title),
                    style = MaterialTheme.typography.titleLarge,
                    color = c.ink,
                    modifier = Modifier.padding(start = 4.dp),
                )
            },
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
                        }
                        Box(Modifier.fillMaxWidth().padding(start = 16.dp).size(1.dp).background(c.line))
                    }
                }
            }
        }
    }
}
