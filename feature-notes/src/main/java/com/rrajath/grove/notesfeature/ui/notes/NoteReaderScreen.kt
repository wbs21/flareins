package com.rrajath.grove.notesfeature.ui.notes

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.flareins.engine.Engine
import com.flareins.engine.BacklinkContext
import com.flareins.engine.Frontmatter
import com.flareins.engine.MarkdownParser
import com.rrajath.grove.notesfeature.R
import com.rrajath.grove.coreui.ui.components.GroveDropdownMenu
import com.rrajath.grove.coreui.ui.components.Pill
import com.rrajath.grove.coreui.ui.components.ReadEditToggle
import com.rrajath.grove.coreui.ui.screens.IconGlyph
import com.rrajath.grove.coreui.ui.theme.PlexMono
import com.rrajath.grove.coreui.ui.theme.PlexSans
import com.rrajath.grove.coreui.ui.theme.PlexSerif
import com.rrajath.grove.coreui.ui.theme.grove
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Obsidian-compatible Markdown reader with FlareIns' top bar, typography and link counts. */
@Composable
fun NoteReaderScreen(
    engine: Engine,
    path: String,
    onBack: () -> Unit,
    onEdit: () -> Unit,
    onOpenNote: (String) -> Unit,
    onRename: (String) -> Unit,
    onDelete: (deleteAttachments: Boolean) -> Unit,
) {
    val c = MaterialTheme.grove
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    var text by remember(path) { mutableStateOf<String?>(null) }
    var outLinks by remember(path) { mutableIntStateOf(0) }
    var backLinks by remember(path) { mutableIntStateOf(0) }
    var backlinkItems by remember(path) { mutableStateOf<List<BacklinkContext>>(emptyList()) }
    var menuOpen by remember(path) { mutableStateOf(false) }
    var renameOpen by remember(path) { mutableStateOf(false) }
    var deleteOpen by remember(path) { mutableStateOf(false) }
    var deleteAttachments by remember(path) { mutableStateOf(false) }
    var attachmentCount by remember(path) { mutableIntStateOf(0) }
    var backlinkCount by remember(path) { mutableIntStateOf(0) }
    var danglingLinks by remember(path) { mutableStateOf<Set<String>>(emptySet()) }
    var missingLink by remember(path) { mutableStateOf<String?>(null) }
    var allBacklinksShown by remember(path) { mutableStateOf(false) }
    var tocOpen by remember(path) { mutableStateOf(false) }
    val scroll = rememberScrollState()
    val headingAnchors = remember(path) { mutableStateListOf<HeadingAnchor>() }

    LaunchedEffect(path) {
        val loaded = withContext(Dispatchers.IO) {
            runCatching { engine.vault.read(path) }.getOrNull()
        }
        text = loaded
        if (loaded != null) {
            val loaded: Pair<Pair<Int, Int>, Set<String>> = withContext(Dispatchers.IO) {
                runCatching {
                    val outbound = engine.outboundLinks(path)
                    (outbound.size to engine.backlinks(path).size) to
                        outbound.filter { it.dangling }
                            .map { wikiTargetKey(it.targetPage) }
                            .toSet()
                }.getOrElse { Pair(0 to 0, emptySet<String>()) }
            }
            val counts = loaded.first
            val dangling = loaded.second
            outLinks = counts.first
            backLinks = counts.second
            danglingLinks = dangling
            backlinkItems = withContext(Dispatchers.IO) {
                runCatching { engine.backlinkContexts(path) }.getOrDefault(emptyList())
            }
        }
    }

    val parsed = remember(text) { text?.let { MarkdownParser.parse(it, path) } }
    val title = parsed?.frontmatter?.scalarValue("title")
        ?: parsed?.title
        ?: path.substringAfterLast('/').removeSuffix(".md")
    val body = remember(text, title) {
        text?.let { raw ->
            Frontmatter.split(raw).second.replaceFirst(Regex("^#\\s+.*(?:\\n|$)"), "")
        }.orEmpty()
    }
    val properties = parsed?.frontmatter?.lines
        ?.mapNotNull { it.substringBefore(':').trim().takeIf { key -> key.isNotEmpty() } }
        .orEmpty()
    val isExcalidraw = remember(path) { path.endsWith(".excalidraw.md", ignoreCase = true) }
    val excalidrawPreview = remember(path) { excalidrawPreviewPath(path) }
    val imageLoader: suspend (String) -> MarkdownImage? = { target ->
        withContext(Dispatchers.IO) {
            val resolved = runCatching {
                resolveAttachmentPath(engine, target, path)
            }.getOrNull() ?: return@withContext null
            val signature = runCatching {
                engine.vault.signature(resolved)
            }.getOrNull()
            val cacheKey = signature?.let { "$resolved|${it.text}" } ?: resolved
            MarkdownImage(cacheKey) {
                runCatching { engine.vault.readBytes(resolved) }.getOrNull()
            }
        }
    }

    LaunchedEffect(path, body) { headingAnchors.clear() }

    Column(
        Modifier
            .fillMaxSize()
            .background(c.bg)
            .navigationBarsPadding(),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = 10.dp, top = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                title,
                style = MaterialTheme.typography.titleMedium,
                color = c.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (headingAnchors.isNotEmpty()) {
                IconGlyph("☰", onClick = { tocOpen = true })
            }
            ReadEditToggle(isEditing = false, onToggle = onEdit)
            Box {
                IconGlyph("⋯", onClick = { menuOpen = true })
                GroveDropdownMenu(
                    expanded = menuOpen,
                    onDismissRequest = { menuOpen = false },
                ) {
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
                            deleteOpen = true
                        },
                    )
                }
            }
        }

        if (text == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = c.accent, strokeWidth = 2.dp)
            }
        } else {
            Column(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(scroll)
                    .padding(horizontal = 20.dp),
            ) {
                if (properties.isNotEmpty()) {
                    Row(
                        Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            stringResource(R.string.note_properties),
                            fontFamily = PlexSans,
                            fontSize = 10.5.sp,
                            color = c.ink3,
                        )
                        properties.take(6).forEach { key ->
                            Pill(key, c.ink2, c.surface2)
                        }
                    }
                }
                Text(
                    title,
                    fontFamily = PlexSerif,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 27.sp,
                    lineHeight = 1.25.em,
                    color = c.ink,
                    modifier = Modifier.padding(top = 4.dp, bottom = 2.dp),
                )
                Text(
                    path,
                    fontFamily = PlexMono,
                    fontSize = 10.sp,
                    color = c.ink3,
                    modifier = Modifier.padding(bottom = 14.dp),
                )
                if (isExcalidraw && excalidrawPreview != null) {
                    // The companion plugin caches a rendered SVG beside the note;
                    // show the sketch instead of the compressed-json source block.
                    NoteImage(
                        target = excalidrawPreview,
                        load = imageLoader,
                        missingText = stringResource(R.string.note_excalidraw_preview_missing),
                    )
                } else if (body.isNotBlank()) {
                    MarkdownBody(
                        body,
                        onWikiClick = { raw ->
                            scope.launch {
                                val resolved = withContext(Dispatchers.IO) {
                                    runCatching { resolveNoteLink(engine, raw, path) }.getOrNull()
                                }
                                when {
                                    resolved == null -> {
                                        if (linkedNotePath(raw, path) == null) {
                                            android.widget.Toast.makeText(
                                                context,
                                                R.string.note_link_missing,
                                                android.widget.Toast.LENGTH_SHORT,
                                            ).show()
                                        } else {
                                            missingLink = raw
                                        }
                                    }
                                    resolved != path -> onOpenNote(resolved)
                                }
                            }
                        },
                        danglingLinks = danglingLinks,
                        imageLoader = imageLoader,
                        onHeadingLayout = { headingTitle, level, offset ->
                            if (headingAnchors.none {
                                    it.title == headingTitle && abs(it.offset - offset) < 0.5f
                                }
                            ) {
                                headingAnchors.add(HeadingAnchor(headingTitle, level, offset))
                                headingAnchors.sortBy { it.offset }
                            }
                        },
                    )
                } else {
                    Text(
                        stringResource(R.string.note_empty_body),
                        fontFamily = PlexSans,
                        fontSize = 13.sp,
                        color = c.ink3,
                    )
                }
                if (backlinkItems.isNotEmpty()) {
                    Text(
                        stringResource(R.string.note_backlinks),
                        fontFamily = PlexSans,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 13.sp,
                        color = c.ink2,
                        modifier = Modifier.padding(top = 26.dp, bottom = 6.dp),
                    )
                    val visibleBacklinks =
                        if (allBacklinksShown) backlinkItems else backlinkItems.take(20)
                    visibleBacklinks.forEach { backlink ->
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .clickable { onOpenNote(backlink.ref.sourcePath) }
                                .padding(vertical = 7.dp),
                        ) {
                            Text(
                                backlink.ref.sourcePath.substringAfterLast('/').removeSuffix(".md"),
                                fontFamily = PlexSans,
                                fontWeight = FontWeight.Medium,
                                fontSize = 13.5.sp,
                                color = c.accent,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                backlink.ref.sourcePath,
                                fontFamily = PlexMono,
                                fontSize = 10.sp,
                                color = c.ink3,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (backlink.snippet.isNotBlank()) {
                                Text(
                                    backlink.snippet,
                                    fontFamily = PlexSerif,
                                    fontSize = 12.5.sp,
                                    color = c.ink2,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(top = 2.dp),
                                )
                            }
                        }
                    }
                    if (backlinkItems.size > 20) {
                        TextButton(onClick = { allBacklinksShown = !allBacklinksShown }) {
                            Text(
                                if (allBacklinksShown) {
                                    stringResource(R.string.note_backlinks_less)
                                } else {
                                    pluralStringResource(
                                        R.plurals.note_backlinks_more,
                                        backlinkItems.size - 20,
                                        backlinkItems.size - 20,
                                    )
                                },
                                fontFamily = PlexSans,
                                fontSize = 13.sp,
                                color = c.accent,
                            )
                        }
                    }
                }
                Spacer(Modifier.height(24.dp))
            }
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(c.surface)
                    .padding(horizontal = 18.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stringResource(R.string.note_refs, outLinks, backLinks),
                    fontFamily = PlexMono,
                    fontSize = 10.5.sp,
                    color = c.ink3,
                )
            }
        }
    }

    if (tocOpen) {
        AlertDialog(
            onDismissRequest = { tocOpen = false },
            title = { Text(stringResource(R.string.note_toc)) },
            text = {
                Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                    headingAnchors.forEach { heading ->
                        Text(
                            heading.title,
                            fontFamily = PlexSans,
                            fontWeight = if (heading.level <= 2) FontWeight.SemiBold else FontWeight.Normal,
                            fontSize = (16 - heading.level).coerceAtLeast(12).sp,
                            color = c.ink,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    tocOpen = false
                                    scope.launch { scroll.animateScrollTo(heading.offset.toInt()) }
                                }
                                .padding(start = ((heading.level - 1) * 14).dp, top = 8.dp, bottom = 8.dp),
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { tocOpen = false }) {
                    Text(stringResource(android.R.string.ok))
                }
            },
        )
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
                        stringResource(R.string.note_delete_body, title),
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
            initial = title,
            confirmLabel = stringResource(R.string.note_rename_confirm),
            onDismiss = { renameOpen = false },
            onConfirm = { newTitle ->
                renameOpen = false
                onRename(newTitle)
            },
            contextLabel = stringResource(R.string.note_rename_context),
            placeholder = stringResource(R.string.note_rename_hint),
        )
    }

    missingLink?.let { raw ->
        val targetPath = linkedNotePath(raw, path)
        AlertDialog(
            onDismissRequest = { missingLink = null },
            containerColor = c.surface,
            title = {
                Text(
                    stringResource(R.string.note_link_create_title),
                    fontFamily = PlexSans, fontWeight = FontWeight.SemiBold,
                    fontSize = 16.sp, color = c.ink,
                )
            },
            text = {
                Text(
                    stringResource(
                        R.string.note_link_create_body,
                        targetPath?.removeSuffix(".md") ?: raw,
                    ),
                    fontFamily = PlexSans, fontSize = 14.sp, color = c.ink2,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    missingLink = null
                    scope.launch {
                        val created = withContext(Dispatchers.IO) {
                            runCatching { createLinkedNote(engine, raw, path) }.getOrNull()
                        }
                        if (created != null) {
                            onOpenNote(created)
                        } else {
                            android.widget.Toast.makeText(
                                context,
                                R.string.note_link_create_failed,
                                android.widget.Toast.LENGTH_SHORT,
                            ).show()
                        }
                    }
                }) {
                    Text(
                        stringResource(R.string.action_create),
                        color = c.accent,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { missingLink = null }) {
                    Text(stringResource(R.string.action_cancel), color = c.ink2)
                }
            },
        )
    }
}
