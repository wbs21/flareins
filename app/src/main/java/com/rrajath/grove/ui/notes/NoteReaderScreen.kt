package com.rrajath.grove.ui.notes

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.flareins.engine.Engine
import com.flareins.engine.Frontmatter
import com.flareins.engine.MarkdownParser
import com.rrajath.grove.R
import com.rrajath.grove.ui.components.GroveTopBar
import com.rrajath.grove.ui.components.Pill
import com.rrajath.grove.ui.components.ReadEditToggle
import com.rrajath.grove.ui.screens.IconGlyph
import com.rrajath.grove.ui.theme.PlexMono
import com.rrajath.grove.ui.theme.PlexSans
import com.rrajath.grove.ui.theme.PlexSerif
import com.rrajath.grove.ui.theme.grove
import com.rrajath.grove.ui.util.backArrowGlyph
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Obsidian-compatible Markdown reader with Bloom's top bar, typography and link counts. */
@Composable
fun NoteReaderScreen(
    engine: Engine,
    path: String,
    onBack: () -> Unit,
    onEdit: () -> Unit,
    onOpenNote: (String) -> Unit,
    onRename: (String) -> Unit,
) {
    val c = MaterialTheme.grove
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    var text by remember(path) { mutableStateOf<String?>(null) }
    var outLinks by remember(path) { mutableIntStateOf(0) }
    var backLinks by remember(path) { mutableIntStateOf(0) }
    var renameOpen by remember(path) { mutableStateOf(false) }

    LaunchedEffect(path) {
        val loaded = withContext(Dispatchers.IO) {
            runCatching { engine.vault.read(path) }.getOrNull()
        }
        text = loaded
        if (loaded != null) {
            val counts = withContext(Dispatchers.IO) {
                runCatching { engine.outboundLinks(path).size to engine.backlinks(path).size }
                    .getOrDefault(0 to 0)
            }
            outLinks = counts.first
            backLinks = counts.second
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
                    title,
                    style = MaterialTheme.typography.titleMedium,
                    color = c.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(start = 4.dp),
                )
            },
            actions = {
                ReadEditToggle(isEditing = false, onToggle = onEdit)
                IconGlyph("⋯", onClick = { renameOpen = true })
            },
        )

        if (text == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = c.accent, strokeWidth = 2.dp)
            }
        } else {
            Column(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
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
                if (body.isNotBlank()) {
                    MarkdownBody(
                        body,
                        onWikiClick = { raw ->
                            scope.launch {
                                val resolved = withContext(Dispatchers.IO) {
                                    runCatching { resolveNoteLink(engine, raw, path) }.getOrNull()
                                }
                                when {
                                    resolved == null -> android.widget.Toast.makeText(
                                        context,
                                        R.string.note_link_missing,
                                        android.widget.Toast.LENGTH_SHORT,
                                    ).show()
                                    resolved != path -> onOpenNote(resolved)
                                }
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

    if (renameOpen) {
        com.rrajath.grove.ui.components.NameDialog(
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
}
