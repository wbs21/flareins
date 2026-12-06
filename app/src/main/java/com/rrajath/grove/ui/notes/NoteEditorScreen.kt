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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import com.flareins.engine.Engine
import com.rrajath.grove.R
import com.rrajath.grove.ui.components.EditorMenuFab
import com.rrajath.grove.ui.components.GroveDropdownMenu
import com.rrajath.grove.ui.components.GroveTopBar
import com.rrajath.grove.ui.components.ReadEditToggle
import com.rrajath.grove.ui.components.rememberImeVisible
import com.rrajath.grove.ui.editor.EditorToolbar
import com.rrajath.grove.ui.editor.SuggestionSlotHeight
import com.rrajath.grove.ui.editor.currentLineHighlight
import com.rrajath.grove.ui.screens.IconGlyph
import com.rrajath.grove.ui.theme.PlexMono
import com.rrajath.grove.ui.theme.grove
import com.rrajath.grove.ui.util.backArrowGlyph
import java.io.ByteArrayInputStream
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val NOTE_DATE_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

/**
 * Source editor for an Obsidian Markdown file. Writes bytes back through the
 * notes engine, which preserves frontmatter exactly as typed and updates the
 * search index. Auto-saves after a short pause; Back and Preview flush first.
 *
 * Layout mirrors Bloom's note editor: a bare top bar, the source field with
 * Markdown syntax highlighting and a current-line band, the floating editor
 * menu, and the formatting toolbar pinned directly above the keyboard.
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
    val keyboard = LocalSoftwareKeyboardController.current
    val textState = rememberTextFieldState()
    fun applyEdit(edit: MarkdownEdit) {
        textState.edit {
            replace(0, length, edit.text)
            selection = edit.selection
        }
    }

    fun wrap(open: String, close: String = open, placeholder: String = "") {
        applyEdit(
            MarkdownEditing.wrap(textState.text.toString(), textState.selection, open, close, placeholder),
        )
    }

    fun insert(snippet: String, selectFrom: Int = snippet.length, selectTo: Int = selectFrom) {
        applyEdit(
            MarkdownEditing.insert(
                textState.text.toString(),
                textState.selection,
                snippet,
                selectFrom,
                selectTo,
            ),
        )
    }

    fun appendImage(assetPath: String) {
        val cursor = textState.selection.start.coerceIn(0, textState.text.length)
        val prefix = if (cursor == 0 || textState.text[cursor - 1] == '\n') "" else "\n"
        val suffix = if (cursor == textState.text.length || textState.text[cursor] == '\n') "" else "\n"
        insert("$prefix![[$assetPath]]$suffix")
    }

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
            appendImage(imported)
        }
    }
    val focus = remember { FocusRequester() }
    val scroll = rememberScrollState()
    val imeVisible by rememberImeVisible()
    val highlight = remember(c) { MarkdownSyntaxHighlight(c, trailingBlankLines = 2) }
    var textLayout by remember { mutableStateOf<TextLayoutResult?>(null) }
    var loaded by remember(path) { mutableStateOf(false) }
    var dirty by remember(path) { mutableStateOf(false) }
    var renameOpen by remember(path) { mutableStateOf(false) }
    var menuOpen by remember(path) { mutableStateOf(false) }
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
        dirty = false
    }

    LaunchedEffect(path) {
        val text = withContext(Dispatchers.IO) {
            runCatching { engine.vault.read(path) }.getOrDefault("")
        }
        textState.setTextAndPlaceCursorAtEnd(text)
        loaded = true
        focus.requestFocus()
    }

    LaunchedEffect(path, loaded) {
        if (!loaded) return@LaunchedEffect
        snapshotFlow { textState.text.toString() }
            .drop(1)
            .onEach { dirty = true }
            .debounce(600)
            .collectLatest { saveNow() }
    }

    BackHandler {
        scope.launch {
            saveNow()
            onBack()
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(c.bg)
            // Union, not sum: with the keyboard up the IME inset already spans the
            // bottom edge, so adding the navigation-bar inset would leave a gap.
            .windowInsetsPadding(
                WindowInsets.navigationBars.union(WindowInsets.ime)
                    .only(WindowInsetsSides.Bottom),
            ),
    ) {
        GroveTopBar(
            leading = {
                IconGlyph(backArrowGlyph(), onClick = {
                    scope.launch {
                        saveNow()
                        onBack()
                    }
                })
                if (dirty) {
                    Icon(
                        Icons.Outlined.Save,
                        contentDescription = stringResource(R.string.note_save),
                        tint = c.green,
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { scope.launch { saveNow() } }
                            .padding(10.dp),
                    )
                }
            },
            title = {},
            actions = {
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
            Box(Modifier.weight(1f).fillMaxWidth()) {
                BasicTextField(
                    state = textState,
                    outputTransformation = highlight,
                    lineLimits = TextFieldLineLimits.MultiLine(),
                    textStyle = TextStyle(
                        fontFamily = PlexMono,
                        fontSize = 13.5.sp,
                        lineHeight = 1.85.em,
                        color = c.ink,
                    ),
                    cursorBrush = SolidColor(c.accent),
                    scrollState = scroll,
                    onTextLayout = { getResult -> textLayout = getResult() },
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(
                            start = 14.dp,
                            end = 14.dp,
                            top = 8.dp,
                            bottom = if (imeVisible) SuggestionSlotHeight else 80.dp,
                        )
                        .currentLineHighlight(
                            enabled = true,
                            textState = textState,
                            scrollState = scroll,
                            layout = { textLayout },
                            bleed = 14.dp,
                        )
                        .focusRequester(focus),
                )

                Box(
                    Modifier
                        .align(Alignment.BottomEnd)
                        .padding(end = 16.dp, bottom = if (imeVisible) 7.dp else 16.dp),
                ) {
                    EditorMenuFab(
                        onClick = { menuOpen = true },
                        compact = imeVisible,
                    )
                    GroveDropdownMenu(
                        expanded = menuOpen,
                        onDismissRequest = { menuOpen = false },
                    ) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.note_save)) },
                            onClick = {
                                menuOpen = false
                                scope.launch { saveNow() }
                            },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.note_attach_image)) },
                            onClick = {
                                menuOpen = false
                                attachPicker.launch(arrayOf("image/*"))
                            },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.note_rename)) },
                            onClick = {
                                menuOpen = false
                                renameOpen = true
                            },
                        )
                    }
                }
            }

            if (imeVisible) {
                EditorToolbar(
                    onWrap = { marker ->
                        when (marker) {
                            '*' -> wrap("**")
                            '/' -> wrap("*")
                            '_' -> wrap("<u>", "</u>")
                            '~' -> wrap("`")
                            else -> wrap(marker.toString())
                        }
                    },
                    onInsert = { snippet -> insert(snippet) },
                    onLink = {
                        applyEdit(
                            MarkdownEditing.link(
                                textState.text.toString(),
                                textState.selection,
                            ),
                        )
                    },
                    onHeading = {
                        applyEdit(
                            MarkdownEditing.cycleHeading(
                                textState.text.toString(),
                                textState.selection.start,
                            ),
                        )
                    },
                    onIndent = { delta ->
                        applyEdit(
                            MarkdownEditing.indent(
                                textState.text.toString(),
                                textState.selection,
                                delta,
                            ),
                        )
                    },
                    onTimestamp = {
                        insert(LocalDateTime.now().toLocalDate().format(DateTimeFormatter.ISO_LOCAL_DATE))
                    },
                    onTimestampLongPress = {
                        insert(LocalDateTime.now().format(NOTE_DATE_TIME))
                    },
                    onAttach = {
                        keyboard?.hide()
                        attachPicker.launch(arrayOf("image/*"))
                    },
                )
            }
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
