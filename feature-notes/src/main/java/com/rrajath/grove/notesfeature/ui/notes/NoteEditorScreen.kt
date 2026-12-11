package com.rrajath.grove.notesfeature.ui.notes

import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontWeight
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
import com.rrajath.grove.notesfeature.R
import com.rrajath.grove.coreui.ui.components.EditorMenuFab
import com.rrajath.grove.coreui.ui.components.GroveDropdownMenu
import com.rrajath.grove.coreui.ui.components.LocalFlareInsBackController
import com.rrajath.grove.coreui.ui.components.ReadEditToggle
import com.rrajath.grove.coreui.ui.components.rememberImeVisible
import com.rrajath.grove.coreui.ui.editor.EditorToolbar
import com.rrajath.grove.coreui.ui.editor.SuggestionSlotHeight
import com.rrajath.grove.coreui.ui.editor.currentLineHighlight
import com.rrajath.grove.coreui.ui.screens.IconGlyph
import com.rrajath.grove.coreui.ui.theme.PlexMono
import com.rrajath.grove.coreui.ui.theme.PlexSans
import com.rrajath.grove.coreui.ui.theme.grove
import com.rrajath.grove.coreui.ui.util.backArrowGlyph
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private const val SAVE_RETRY_INITIAL_MS = 2_000L
private const val SAVE_RETRY_MAX_MS = 30_000L

private val NOTE_DATE_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

/**
 * Source editor for an Obsidian Markdown file. Writes bytes back through the
 * notes engine, which preserves frontmatter exactly as typed and updates the
 * search index. Auto-saves after a short pause; Back and Preview flush first.
 *
 * Layout mirrors FlareIns' note editor: a bare top bar, the source field with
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
    onDelete: (deleteAttachments: Boolean) -> Unit,
    /** Set by the New note action: an untouched/empty note is deleted on leave. */
    isNew: Boolean = false,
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
                    val input = context.contentResolver.openInputStream(uri)
                        ?: error("Cannot read image")
                    // Keep imports beside the note so Flare notes stay inside
                    // FlareIns/notes/ and the attachment travels with them.
                    val noteDirectory = path.substringBeforeLast('/', "")
                    val attachmentDirectory = if (noteDirectory.isEmpty()) {
                        "attachments"
                    } else {
                        "$noteDirectory/attachments"
                    }
                    val assetPath = "$attachmentDirectory/${System.currentTimeMillis()}-$safe"
                    // importAsset closes the stream; don't buffer the whole photo in RAM.
                    engine.importAsset(
                        input = input,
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
    var initialText by remember(path) { mutableStateOf<String?>(null) }
    var renameOpen by remember(path) { mutableStateOf(false) }
    var deleteOpen by remember(path) { mutableStateOf(false) }
    var deleteAttachments by remember(path) { mutableStateOf(false) }
    var attachmentCount by remember(path) { mutableIntStateOf(0) }
    var backlinkCount by remember(path) { mutableIntStateOf(0) }
    var menuOpen by remember(path) { mutableStateOf(false) }
    var saveFailed by remember(path) { mutableStateOf(false) }
    val saveLock = remember(path) { Mutex() }
    val currentTitle = if (loaded) {
        remember(path, textState.text) { noteTitleFromText(textState.text.toString(), path) }
    } else {
        path.substringAfterLast('/').removeSuffix(".md")
    }

    suspend fun saveNow(): Boolean = saveLock.withLock {
        val value = textState.text.toString()
        val saved = withContext(Dispatchers.IO) {
            runCatching { engine.updateNote(path, value) }.isSuccess
        }
        saveFailed = !saved
        saved
    }

    /** Returns false when leaving would discard unsaved edits. */
    suspend fun finishEditing(): Boolean {
        val value = textState.text.toString()
        return if (isNew && (value.isBlank() || value == initialText)) {
            // A new note that never got content is discarded, not saved as an
            // "Untitled" file.
            withContext(Dispatchers.IO) {
                runCatching { engine.deleteNote(path) }
            }
            true
        } else {
            saveNow()
        }
    }

    fun notifySaveFailed() {
        android.widget.Toast.makeText(
            context,
            R.string.note_save_failed,
            android.widget.Toast.LENGTH_SHORT,
        ).show()
    }

    val backController = LocalFlareInsBackController.current
    val leave: (() -> Unit) -> Unit = { after ->
        scope.launch {
            if (finishEditing()) after() else notifySaveFailed()
        }
    }
    DisposableEffect(backController) {
        backController?.handler = leave
        onDispose {
            if (backController?.handler === leave) backController.handler = null
        }
    }

    LaunchedEffect(path) {
        val text = withContext(Dispatchers.IO) {
            runCatching { engine.vault.read(path) }.getOrDefault("")
        }
        initialText = text
        textState.setTextAndPlaceCursorAtEnd(text)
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

    // A failed write is retried with exponential backoff while the editor stays
    // open, so a transient storage error heals without hammering the vault.
    LaunchedEffect(path, saveFailed) {
        if (!saveFailed) return@LaunchedEffect
        var wait = SAVE_RETRY_INITIAL_MS
        while (true) {
            delay(wait)
            if (saveNow()) break
            wait = (wait * 2).coerceAtMost(SAVE_RETRY_MAX_MS)
        }
    }

    BackHandler { leave(onBack) }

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
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (saveFailed) {
                Text(
                    stringResource(R.string.note_save_failed),
                    fontFamily = PlexSans,
                    fontSize = 12.sp,
                    color = c.red,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { scope.launch { saveNow() } }
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                )
            }
            ReadEditToggle(
                isEditing = true,
                onToggle = {
                    scope.launch {
                        val value = textState.text.toString()
                        if (isNew && (value.isBlank() || value == initialText)) {
                            finishEditing()
                            onBack()
                        } else if (saveNow()) {
                            onPreview()
                        } else {
                            notifySaveFailed()
                        }
                    }
                },
            )
        }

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
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.note_delete), color = c.red) },
                            onClick = {
                                menuOpen = false
                                deleteAttachments = false
                                deleteOpen = true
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

    LaunchedEffect(deleteOpen) {
        if (deleteOpen) {
            val counts = withContext(Dispatchers.IO) {
                runCatching {
                    engine.assets(linkedFrom = path).size to engine.backlinks(path).size
                }.getOrDefault(0 to 0)
            }
            attachmentCount = counts.first
            backlinkCount = counts.second
        }
    }

    if (deleteOpen) {
        AlertDialog(
            onDismissRequest = { deleteOpen = false },
            containerColor = c.surface,
            title = {
                Text(
                    stringResource(R.string.note_delete_title),
                    fontFamily = PlexSans, fontWeight = FontWeight.SemiBold,
                    fontSize = 16.sp, color = c.ink,
                )
            },
            text = {
                Column {
                    Text(
                        stringResource(R.string.note_delete_body, currentTitle),
                        fontFamily = PlexSans, fontSize = 14.sp, color = c.ink2,
                    )
                    if (backlinkCount > 0) {
                        Text(
                            pluralStringResource(
                                R.plurals.note_delete_backlinks,
                                backlinkCount,
                                backlinkCount,
                            ),
                            fontFamily = PlexSans,
                            fontSize = 13.sp,
                            color = c.ink3,
                            modifier = Modifier.padding(top = 8.dp),
                        )
                    }
                    if (attachmentCount > 0) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clickable { deleteAttachments = !deleteAttachments }
                                .padding(top = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(
                                checked = deleteAttachments,
                                onCheckedChange = { deleteAttachments = it },
                            )
                            Text(
                                stringResource(R.string.note_delete_attachments),
                                fontFamily = PlexSans, fontSize = 14.sp, color = c.ink2,
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    deleteOpen = false
                    onDelete(deleteAttachments)
                }) {
                    Text(
                        stringResource(R.string.note_delete_confirm),
                        color = c.red,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteOpen = false }) {
                    Text(stringResource(R.string.action_cancel), color = c.ink2)
                }
            },
        )
    }

    if (renameOpen) {
        com.rrajath.grove.coreui.ui.components.NameDialog(
            title = stringResource(R.string.note_rename),
            initial = currentTitle,
            confirmLabel = stringResource(R.string.note_rename_confirm),
            onDismiss = { renameOpen = false },
            onConfirm = { newTitle ->
                renameOpen = false
                scope.launch {
                    // Renaming reads the file from disk; never let a failed save
                    // replace the editor with a stale version.
                    if (saveNow()) {
                        onRename(newTitle)
                    } else {
                        android.widget.Toast.makeText(
                            context,
                            R.string.note_rename_failed,
                            android.widget.Toast.LENGTH_SHORT,
                        ).show()
                    }
                }
            },
            contextLabel = stringResource(R.string.note_rename_context),
            placeholder = stringResource(R.string.note_rename_hint),
        )
    }
}
