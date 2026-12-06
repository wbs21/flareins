package com.rrajath.grove.ui.notes

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.flareins.engine.Engine
import com.rrajath.grove.R
import com.rrajath.grove.ui.components.GroveTopBar
import com.rrajath.grove.ui.components.ReadEditToggle
import com.rrajath.grove.ui.screens.IconGlyph
import com.rrajath.grove.ui.theme.PlexMono
import com.rrajath.grove.ui.theme.grove
import com.rrajath.grove.ui.util.backArrowGlyph
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Source editor for an Obsidian Markdown file. Writes bytes back through the
 * notes engine, which preserves frontmatter exactly as typed and updates the
 * search index. Auto-saves after a short pause; Back and Preview flush first.
 */
@OptIn(FlowPreview::class)
@Composable
fun NoteEditorScreen(
    engine: Engine,
    path: String,
    onBack: () -> Unit,
    onPreview: () -> Unit,
) {
    val c = MaterialTheme.grove
    val scope = rememberCoroutineScope()
    val textState = rememberTextFieldState()
    val focus = remember { FocusRequester() }
    val scroll = rememberScrollState()
    var loaded by remember(path) { mutableStateOf(false) }
    var savedAt by remember(path) { mutableStateOf<Long?>(null) }

    suspend fun saveNow() {
        val value = textState.text.toString()
        withContext(Dispatchers.IO) {
            runCatching { engine.updateNote(path, value) }
        }
        savedAt = System.currentTimeMillis()
    }

    LaunchedEffect(path) {
        val text = withContext(Dispatchers.IO) {
            runCatching { engine.vault.read(path) }.getOrDefault("")
        }
        textState.edit { replace(0, length, text) }
        loaded = true
        focus.requestFocus()
    }

    LaunchedEffect(path, loaded) {
        if (!loaded) return@LaunchedEffect
        snapshotFlow { textState.text.toString() }
            .drop(1)
            .debounce(600)
            .collectLatest { saveNow() }
    }

    BackHandler {
        scope.launch {
            saveNow()
            onBack()
        }
    }

    Column(Modifier.fillMaxSize().background(c.bg)) {
        GroveTopBar(
            leading = {
                IconGlyph(backArrowGlyph(), onClick = {
                    scope.launch {
                        saveNow()
                        onBack()
                    }
                })
            },
            title = {
                Text(
                    path.substringAfterLast('/').removeSuffix(".md"),
                    style = MaterialTheme.typography.titleMedium,
                    color = c.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(start = 4.dp),
                )
            },
            actions = {
                Box(
                    Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .clickable {
                            scope.launch { saveNow() }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Outlined.Save,
                        contentDescription = stringResource(R.string.note_save),
                        tint = if (savedAt != null) c.green else c.ink2,
                        modifier = Modifier.size(20.dp),
                    )
                }
                ReadEditToggle(
                    isEditing = true,
                    onToggle = {
                        scope.launch {
                            saveNow()
                            onPreview()
                        }
                    },
                )
            },
        )

        if (!loaded) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = c.accent, strokeWidth = 2.dp)
            }
        } else {
            BasicTextField(
                state = textState,
                lineLimits = TextFieldLineLimits.MultiLine(),
                textStyle = TextStyle(
                    fontFamily = PlexMono,
                    fontSize = 13.sp,
                    lineHeight = 1.75.em,
                    color = c.ink,
                ),
                cursorBrush = SolidColor(c.accent),
                scrollState = scroll,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 14.dp, vertical = 10.dp)
                    .focusRequester(focus),
            )
        }
    }
}
