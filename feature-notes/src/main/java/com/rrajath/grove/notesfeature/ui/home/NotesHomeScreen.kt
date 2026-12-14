package com.rrajath.grove.notesfeature.ui.home

import android.graphics.BitmapFactory
import android.util.LruCache
import android.text.format.DateUtils
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Image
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
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.flareins.engine.Engine
import com.flareins.engine.NoteSummary
import com.rrajath.grove.coremodel.AppDispatchers
import com.rrajath.grove.notesfeature.R
import com.rrajath.grove.notesfeature.ui.notes.decodeSvgImage
import com.rrajath.grove.notesfeature.ui.notes.excalidrawPreviewPath
import com.rrajath.grove.notesfeature.ui.notes.isSvgDocument
import com.rrajath.grove.notesfeature.ui.notes.resolveAttachmentPath
import com.rrajath.grove.coreui.ui.theme.PlexMono
import com.rrajath.grove.coreui.ui.theme.PlexSans
import com.rrajath.grove.coreui.ui.theme.grove
import com.rrajath.grove.coreui.ui.util.imageCacheBudgetKb
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.withContext

/**
 * P1 notes surface: a mobile-first flat list over the Markdown engine. Reading
 * and editing are wired in the next step; this screen proves the storage split
 * and gives the top-bar tab something real to render.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NotesHomeScreen(
    engine: () -> Engine,
    onOpenNote: (String) -> Unit,
    onEditNote: (String) -> Unit,
    onNewNote: () -> Unit,
    modifier: Modifier = Modifier,
    dispatchers: AppDispatchers = AppDispatchers(),
    viewModel: NotesHomeViewModel = viewModel(
        factory = NotesHomeViewModel.factory(engine(), dispatchers),
    ),
) {
    val c = MaterialTheme.grove
    val noteEngine = remember { engine() }
    val state by viewModel.state.collectAsStateWithLifecycle()
    val notes = state.notes
    val loading = state.loading
    val hasMore = state.hasMore
    val loadingMore = state.loadingMore
    val loadMoreFailed = state.loadMoreFailed
    val refreshing by viewModel.refreshing.collectAsStateWithLifecycle()
    val listState = rememberLazyListState()

    // Refresh on a fresh composition and whenever HOME becomes the visible
    // destination again. Returning from the note editor can reuse this
    // composition without restarting LaunchedEffect(Unit), which left newly
    // saved notes invisible until a tab switch.
    LaunchedEffect(Unit) {
        viewModel.refresh()
    }


    // Warm the next few thumbnails just before their rows appear. The cache
    // check keeps repeated scrolls cheap, and work stays on the IO dispatcher.
    LaunchedEffect(listState, notes) {
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }
            .distinctUntilChanged()
            .collect { lastVisible ->
                val end = (lastVisible + THUMBNAIL_PREFETCH_ROWS).coerceAtMost(notes.lastIndex)
                for (index in (lastVisible + 1)..end) {
                    val note = notes[index]
                    val target = thumbnailTarget(note) ?: continue
                    if (NoteThumbnailCache.get("${note.path}|$target") != null) continue
                    withContext(Dispatchers.IO) {
                        loadNoteThumbnail(noteEngine, note.path, target)
                    }
                }
            }
    }

    Box(modifier.fillMaxSize()) {
        PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = { viewModel.refresh() },
            modifier = Modifier.fillMaxSize(),
        ) {
        when {
            loading -> {
                CircularProgressIndicator(
                    color = c.accent,
                    modifier = Modifier.align(Alignment.Center).size(24.dp),
                )
            }
            notes.isEmpty() -> EmptyNotes()
            else -> LazyColumn(Modifier.fillMaxSize(), state = listState) {
                items(notes, key = { it.path }) { note ->
                    NoteRow(
                        note,
                        engine = noteEngine,
                        onClick = { onOpenNote(note.path) },
                        onEdit = { onEditNote(note.path) },
                    )
                    Box(Modifier.fillMaxWidth().height(1.dp).background(c.line))
                }
                if (hasMore) {
                    item(key = "notes-load-more") {
                        if (loadMoreFailed) {
                            Box(
                                Modifier.fillMaxWidth().padding(vertical = 8.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                TextButton(onClick = { viewModel.retryLoadMore() }) {
                                    Text(
                                        stringResource(R.string.notes_load_more_retry),
                                        fontFamily = PlexSans,
                                        fontSize = 13.sp,
                                        color = c.accent,
                                    )
                                }
                            }
                        } else {
                            LaunchedEffect(notes.size, loadingMore) {
                                if (!loadingMore) viewModel.loadMore()
                            }
                            Box(
                                Modifier.fillMaxWidth().padding(vertical = 18.dp),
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
        Box(
            Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 18.dp, bottom = 24.dp)
                .size(56.dp)
                .clip(RoundedCornerShape(19.dp))
                .background(c.accent)
                .clickable(onClick = onNewNote),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.Default.Add,
                contentDescription = stringResource(R.string.note_new),
                tint = c.accentInk,
                modifier = Modifier.size(24.dp),
            )
        }
    }
}

@Composable
private fun NoteRow(
    note: NoteSummary,
    engine: Engine,
    onClick: () -> Unit,
    onEdit: () -> Unit,
) {
    val c = MaterialTheme.grove
    val title = note.title?.takeIf { it.isNotBlank() }
        ?: note.path.substringAfterLast('/').removeSuffix(".md")
    val updated = remember(note.updatedAt) {
        if (note.updatedAt <= 0L) "" else DateUtils.getRelativeTimeSpanString(
            note.updatedAt,
            System.currentTimeMillis(),
            DateUtils.MINUTE_IN_MILLIS,
        ).toString()
    }
    // The engine's preview is the first two readable body lines, which includes
    // the H1 we already render as the title. Drop that line so the row doesn't
    // repeat itself. Excalidraw notes would only show drawing data, so their
    // thumbnail carries the meaning instead.
    val preview = remember(note.preview, title, note.isExcalidraw) {
        if (note.isExcalidraw) {
            ""
        } else {
            note.preview.lineSequence()
                .map { it.trim() }
                .filter { it.isNotEmpty() && it != title }
                .take(2)
                .joinToString("\n")
        }
    }

    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick),
        verticalAlignment = Alignment.Top,
    ) {
        Column(Modifier.weight(1f).padding(start = 16.dp, top = 12.dp, bottom = 13.dp, end = 6.dp)) {
            Text(
                title,
                fontFamily = PlexSans,
                fontWeight = FontWeight.SemiBold,
                fontSize = 16.5.sp,
                color = c.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (preview.isNotBlank()) {
                Text(
                    preview,
                    fontFamily = PlexSans,
                    fontSize = 13.sp,
                    color = c.ink2,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 3.dp),
                )
            }
            Row(
                Modifier.padding(top = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                // The file name is intentionally omitted; the date leads the
                // metadata row, left-aligned under the title.
                if (updated.isNotEmpty()) {
                    Text(updated, fontFamily = PlexMono, fontSize = 10.sp, color = c.ink3)
                }
                if (note.tags.isNotEmpty()) {
                    Text(
                        "#${note.tags.first()}",
                        fontFamily = PlexSans,
                        fontWeight = FontWeight.Medium,
                        fontSize = 10.sp,
                        color = c.accent,
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .background(c.accentSoft)
                            .padding(horizontal = 5.dp, vertical = 1.dp),
                    )
                }
            }
        }
        thumbnailTarget(note)?.let { target ->
            NoteThumbnail(
                engine = engine,
                notePath = note.path,
                target = target,
                modifier = Modifier.padding(top = 12.dp, end = 6.dp),
            )
        }
        Icon(
            Icons.Outlined.Edit,
            contentDescription = stringResource(R.string.note_edit),
            tint = c.ink3,
            modifier = Modifier
                .padding(top = 12.dp, end = 12.dp)
                .size(18.dp)
                .clickable(onClick = onEdit),
        )
    }
}

/** Image shown beside a note: its first embed, or the Excalidraw sketch preview. */
private fun thumbnailTarget(note: NoteSummary): String? =
    note.firstImage ?: if (note.isExcalidraw) excalidrawPreviewPath(note.path) else null

/** Loads or re-decodes one list thumbnail. Call on the IO dispatcher. */
private fun loadNoteThumbnail(engine: Engine, notePath: String, target: String): ImageBitmap? {
    val quickKey = "$notePath|$target"
    val resolved = resolveAttachmentPath(engine, target, notePath)
    if (resolved == null) {
        NoteThumbnailCache.remove(quickKey)
        return null
    }
    val signature = engine.vault.signature(resolved)
    val signatureKey = "${signature?.mtimeMs}:${signature?.size}"
    val cached = NoteThumbnailCache.get(quickKey)
    if (cached?.signature == signatureKey) return cached.bitmap
    val bytes = runCatching { engine.vault.readBytes(resolved) }.getOrNull()
    if (bytes == null) {
        NoteThumbnailCache.remove(quickKey)
        return null
    }
    val image = runCatching { decodeThumbnail(bytes, maxPx = 192) }.getOrNull()
    if (image != null) {
        NoteThumbnailCache.put(quickKey, CachedThumbnail(signatureKey, image))
    } else {
        NoteThumbnailCache.remove(quickKey)
    }
    return image
}

@Composable
private fun NoteThumbnail(
    engine: Engine,
    notePath: String,
    target: String,
    modifier: Modifier = Modifier,
) {
    val c = MaterialTheme.grove
    val quickKey = "$notePath|$target"
    var bitmap by remember(notePath, target) {
        mutableStateOf(NoteThumbnailCache.get(quickKey)?.bitmap)
    }
    LaunchedEffect(notePath, target) {
        bitmap = withContext(Dispatchers.IO) {
            loadNoteThumbnail(engine, notePath, target)
        }
    }
    Box(
        modifier
            .size(56.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(c.surface2),
        contentAlignment = Alignment.Center,
    ) {
        val image = bitmap
        if (image != null) {
            Image(
                bitmap = image,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.size(56.dp),
            )
        } else {
            Icon(
                Icons.Outlined.Image,
                contentDescription = null,
                tint = c.ink3,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

/** Frees decoded list thumbnails when the process comes under memory pressure. */
fun clearNoteThumbnailCache() {
    NoteThumbnailCache.evictAll()
}

private data class CachedThumbnail(val signature: String, val bitmap: ImageBitmap)

/** How many off-screen rows to warm after the last visible one. */
private const val THUMBNAIL_PREFETCH_ROWS = 4

/** Session thumbnail cache keyed by note/target, capped by approximate bitmap bytes. */
private object NoteThumbnailCache : LruCache<String, CachedThumbnail>(
    imageCacheBudgetKb(divisor = 32, floorKb = 2L * 1024, ceilingKb = 16L * 1024),
) {
    override fun sizeOf(key: String, value: CachedThumbnail): Int =
        (value.bitmap.width * value.bitmap.height * 4 / 1024).coerceAtLeast(1)
}

/** Small, sampled decode so a full-resolution camera photo never lands in the list. */
private fun decodeThumbnail(bytes: ByteArray, maxPx: Int): ImageBitmap? {
    if (isSvgDocument(bytes)) return decodeSvgImage(bytes, maxPx)
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    while (bounds.outWidth / (sample * 2) >= maxPx || bounds.outHeight / (sample * 2) >= maxPx) {
        sample *= 2
    }
    val options = BitmapFactory.Options().apply { inSampleSize = sample }
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)?.asImageBitmap()
}

@Composable
private fun EmptyNotes() {
    val c = MaterialTheme.grove
    Column(
        Modifier.fillMaxSize().padding(horizontal = 32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            stringResource(R.string.notes_empty_title),
            fontFamily = PlexSans,
            fontWeight = FontWeight.SemiBold,
            fontSize = 17.sp,
            color = c.ink,
        )
        Text(
            stringResource(R.string.notes_empty_body),
            fontFamily = PlexSans,
            fontSize = 13.sp,
            color = c.ink2,
            modifier = Modifier.padding(top = 6.dp),
        )
    }
}
