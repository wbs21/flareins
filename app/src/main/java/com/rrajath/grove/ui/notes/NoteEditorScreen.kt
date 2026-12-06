package com.rrajath.grove.ui.notes

import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.material.icons.outlined.Image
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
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
import java.io.ByteArrayInputStream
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
    onRename: (String) -> Unit,
) {
    val c = MaterialTheme.grove
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val textState = rememberTextFieldState()
    val attachPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val imported = withContext(Dispatchers.IO) {
                runCatching {
                    val name = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                        ?.use { cursor ->
                            if (cursor.moveToFirst()) cursor.getString(0) else null
                        }
                        ?: "image"
                    val safe = name.replace(Regex("[^A-Za-z0-9._-]"), "-")
                    val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                        ?: error("Cannot read image")
                    val assetPath = "attachments/${System.currentTimeMillis()}-$safe"
                    engine.importAsset(
                        input = ByteArrayInputStream(bytes),
                        path = assetPath,
                        name = safe,
                        mime = context.contentResolver.getType(uri),
                        linkedFrom = path,
                    )
                    assetPath
                }.getOrNull()
            }
            if (imported == null) {
                Toast.makeText(context, R.string.note_attach_failed, Toast.LENGTH_SHORT).show()
                return@launch
            }
            val cursor = textState.selection.start.coerceIn(0, textState.text.length)
            val prefix = if (cursor == 0 || textState.text[cursor - 1] == '\n') "" else "\n"
            val suffix = if (cursor == textState.text.length || textState.text[cursor] == '\n') "" else "\n"
            val snippet = "$prefix![[$imported]]$suffix"
            textState.edit {
                replace(cursor, cursor, snippet)
                selection = TextRange(cursor + snippet.length)
            }
        }
    }
    val focus = remember { FocusRequester() }
    val scroll = rememberScrollState()
    var loaded by remember(path) { mutableStateOf(false) }
    var savedAt by remember(path) { mutableStateOf<Long?>(null) }
    var renameOpen by remember(path) { mutableStateOf(false) }
    val currentTitle = if (loaded) {
        remember(path, textState.text) { noteTitleFromText(textState.text.toString(), path) }
    } else {
        path.substringAfterLast('/').removeSuffix(".md")
    }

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
                        .clickable { attachPicker.launch(arrayOf("image/*")) },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Outlined.Image,
                        contentDescription = stringResource(R.string.note_attach_image),
                        tint = c.ink2,
                        modifier = Modifier.size(20.dp),
                    )
                }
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
                IconGlyph("⋯", onClick = { renameOpen = true })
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

    if (renameOpen) {
        com.rrajath.grove.ui.components.NameDialog(
            title = stringResource(R.string.note_rename),
            initial = currentTitle,
            confirmLabel = stringResource(R.string.note_rename_confirm),
            onDismiss = { renameOpen = false },
            onConfirm = { newTitle ->
                renameOpen = false
                scope.launch {
                    saveNow()
                    onRename(newTitle)
                }
            },
            contextLabel = stringResource(R.string.note_rename_context),
            placeholder = stringResource(R.string.note_rename_hint),
        )
    }
}
