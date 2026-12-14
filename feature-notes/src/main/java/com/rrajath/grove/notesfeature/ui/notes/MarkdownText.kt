package com.rrajath.grove.notesfeature.ui.notes

import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.ClickableText
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.flareins.engine.Frontmatter
import com.rrajath.grove.notesfeature.R
import com.rrajath.grove.coreui.ui.theme.GroveColors
import com.rrajath.grove.coreui.ui.theme.PlexMono
import com.rrajath.grove.coreui.ui.theme.PlexSans
import com.rrajath.grove.coreui.ui.theme.PlexSerif
import com.rrajath.grove.coreui.ui.theme.grove
import com.rrajath.grove.coreui.ui.util.imageCacheBudgetKb
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * A deliberately small Markdown reader for the FlareIns notes tab: headings,
 * paragraphs, lists, task checkboxes, code fences, callouts, blockquotes,
 * `[[wikilinks]]`, inline code, tags, bold and italic. It is not a CommonMark
 * implementation; Obsidian keeps the file, FlareIns just renders the common
 * shapes without rewriting a byte.
 */
/**
 * A note image whose bytes are read lazily: a decoded bitmap already in
 * [ReaderImageCache] is reused without touching the file again.
 */
class MarkdownImage(val cacheKey: String, val read: suspend () -> ByteArray?)

@Composable
fun MarkdownBody(
    markdown: String,
    modifier: Modifier = Modifier,
    onWikiClick: (String) -> Unit = {},
    danglingLinks: Set<String> = emptySet(),
    imageLoader: suspend (String) -> MarkdownImage? = { null },
    onHeadingLayout: ((title: String, level: Int, offset: Float) -> Unit)? = null,
) {
    val c = MaterialTheme.grove
    val body = remember(markdown) { Frontmatter.split(markdown).second }
    val lines = remember(body) { body.replace("\r\n", "\n").split("\n") }

    Column(modifier) {
        var i = 0
        while (i < lines.size) {
            val line = lines[i]
            val trimmed = line.trim()
            when {
                trimmed.isEmpty() -> {
                    Spacer(Modifier.height(8.dp))
                    i++
                }

                trimmed.startsWith("```") || trimmed.startsWith("~~~") -> {
                    val marker = trimmed.take(3)
                    val code = buildList {
                        i++
                        while (i < lines.size && !lines[i].trimStart().startsWith(marker)) {
                            add(lines[i])
                            i++
                        }
                        if (i < lines.size) i++
                    }.joinToString("\n")
                    CodeBlock(code)
                }

                trimmed.startsWith("> [!") -> {
                    val warning = trimmed.contains("[!warning]", ignoreCase = true)
                    val label = stringResource(
                        if (warning) R.string.note_callout_warning else R.string.note_callout_note,
                    )
                    val first = trimmed.replace(Regex("^>\\s*\\[!(note|warning)\\]\\s*", RegexOption.IGNORE_CASE), "")
                    val rest = buildList {
                        i++
                        while (i < lines.size && lines[i].trimStart().startsWith(">")) {
                            add(lines[i].trimStart().removePrefix(">").trim())
                            i++
                        }
                    }
                    Callout(
                        label,
                        (listOf(first) + rest).filter { it.isNotBlank() }.joinToString("\n"),
                        onWikiClick,
                        danglingLinks,
                    )
                }

                trimmed.startsWith("![[") && trimmed.endsWith("]]") -> {
                    NoteImage(trimmed.removePrefix("![[").removeSuffix("]]"), imageLoader)
                    i++
                }

                IMAGE_MD.matches(trimmed) -> {
                    NoteImage(IMAGE_MD.matchEntire(trimmed)!!.groupValues[1], imageLoader)
                    i++
                }

                trimmed.startsWith("#") -> {
                    val level = trimmed.takeWhile { it == '#' }.length.coerceIn(1, 4)
                    val text = trimmed.drop(level).trim()
                    Box(
                        Modifier.onGloballyPositioned { coords ->
                            onHeadingLayout?.invoke(text, level, coords.positionInParent().y)
                        },
                    ) {
                        InlineText(
                            text = text,
                            c = c,
                            style = TextStyle(
                                fontFamily = PlexSans,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = when (level) {
                                    1 -> 24.sp
                                    2 -> 20.sp
                                    3 -> 17.sp
                                    else -> 15.sp
                                },
                                lineHeight = 1.35.em,
                                color = c.ink,
                            ),
                            onWikiClick = onWikiClick,
                            danglingLinks = danglingLinks,
                            modifier = Modifier.padding(top = if (level == 1) 2.dp else 10.dp, bottom = 4.dp),
                        )
                    }
                    i++
                }

                TASK_LINE.matches(trimmed) -> {
                    val match = TASK_LINE.matchEntire(trimmed)!!
                    val done = match.groupValues[1].equals("x", ignoreCase = true)
                    TaskLine(
                        done = done,
                        text = match.groupValues[2],
                        onWikiClick = onWikiClick,
                        danglingLinks = danglingLinks,
                    )
                    i++
                }

                trimmed.startsWith("- ") || trimmed.startsWith("* ") || trimmed.startsWith("+ ") -> {
                    BulletLine(trimmed.drop(2), onWikiClick, danglingLinks)
                    i++
                }

                trimmed == "---" || trimmed == "***" -> {
                    Box(Modifier.fillMaxWidth().height(1.dp).background(c.line).padding(vertical = 6.dp))
                    i++
                }

                else -> {
                    val paragraph = buildList {
                        add(trimmed)
                        i++
                        while (i < lines.size) {
                            val next = lines[i].trim()
                            if (next.isEmpty() || isBlockStart(next)) break
                            add(next)
                            i++
                        }
                    }.joinToString(" ")
                    InlineText(
                        text = paragraph,
                        c = c,
                        style = TextStyle(
                            fontFamily = PlexSerif,
                            fontSize = 15.5.sp,
                            lineHeight = 1.7.em,
                            color = c.ink,
                        ),
                        onWikiClick = onWikiClick,
                        danglingLinks = danglingLinks,
                        modifier = Modifier.padding(bottom = 2.dp),
                    )
                }
            }
        }
    }
}

/** Frees decoded note images when the process comes under memory pressure. */
fun clearReaderImageCache() {
    ReaderImageCache.evictAll()
}

/** Decoded reader images by resolved path + file signature, capped by approximate bitmap bytes. */
private object ReaderImageCache : LruCache<String, ImageBitmap>(
    imageCacheBudgetKb(divisor = 8, floorKb = 8L * 1024, ceilingKb = 64L * 1024),
) {
    override fun sizeOf(key: String, value: ImageBitmap): Int =
        (value.width * value.height * 4 / 1024).coerceAtLeast(1)
}

/** Decode an inline note image on IO, sampled so a full-resolution photo cannot OOM the reader. */
private fun decodeReaderImage(bytes: ByteArray, maxPx: Int = 2048): ImageBitmap? {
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

data class HeadingAnchor(val title: String, val level: Int, val offset: Float)

private val TASK_LINE = Regex("^- \\[([ xX])]\\s+(.*)$")
private val IMAGE_MD = Regex("^!\\[[^]]*]\\((\\S+)\\)$")

private fun isBlockStart(trimmed: String): Boolean =
    trimmed.startsWith("#") ||
        trimmed.startsWith("```") ||
        trimmed.startsWith("~~~") ||
        trimmed.startsWith(">") ||
        trimmed.startsWith("- ") ||
        trimmed.startsWith("* ") ||
        trimmed.startsWith("+ ") ||
        TASK_LINE.matches(trimmed) ||
        trimmed == "---" ||
        trimmed == "***"

@Composable
private fun BulletLine(
    text: String,
    onWikiClick: (String) -> Unit,
    danglingLinks: Set<String> = emptySet(),
) {
    val c = MaterialTheme.grove
    Row(Modifier.fillMaxWidth().padding(start = 2.dp, top = 2.dp, bottom = 2.dp)) {
        Text("•", fontFamily = PlexSans, fontSize = 14.sp, color = c.green, modifier = Modifier.width(16.dp))
        InlineText(
            text = text,
            c = c,
            style = TextStyle(
                fontFamily = PlexSerif,
                fontSize = 15.5.sp,
                lineHeight = 1.65.em,
                color = c.ink,
            ),
            onWikiClick = onWikiClick,
            danglingLinks = danglingLinks,
        )
    }
}

@Composable
private fun TaskLine(
    done: Boolean,
    text: String,
    onWikiClick: (String) -> Unit,
    danglingLinks: Set<String> = emptySet(),
) {
    val c = MaterialTheme.grove
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .size(16.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(if (done) c.green else c.surface)
                .border(1.5.dp, if (done) c.green else c.line2, RoundedCornerShape(4.dp)),
            contentAlignment = Alignment.Center,
        ) {
            if (done) Text("✓", fontFamily = PlexSans, fontSize = 10.sp, color = c.accentInk)
        }
        Spacer(Modifier.width(8.dp))
        InlineText(
            text = text,
            c = c,
            style = TextStyle(
                fontFamily = PlexSans,
                fontSize = 14.sp,
                lineHeight = 1.5.em,
                color = if (done) c.ink3 else c.ink,
                textDecoration = if (done) TextDecoration.LineThrough else null,
            ),
            onWikiClick = onWikiClick,
            danglingLinks = danglingLinks,
        )
    }
}

@Composable
private fun CodeBlock(code: String) {
    val c = MaterialTheme.grove
    Box(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(c.surface2)
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Text(code, fontFamily = PlexMono, fontSize = 12.sp, lineHeight = 1.6.em, color = c.ink)
    }
}

@Composable
private fun Callout(
    label: String,
    text: String,
    onWikiClick: (String) -> Unit,
    danglingLinks: Set<String> = emptySet(),
) {
    val c = MaterialTheme.grove
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp)
            .height(IntrinsicSize.Min)
            .clip(RoundedCornerShape(0.dp, 8.dp, 8.dp, 0.dp)),
    ) {
        Box(Modifier.width(3.dp).fillMaxHeight().background(c.accent))
        Column(Modifier.weight(1f).background(c.accentSoft).padding(horizontal = 10.dp, vertical = 8.dp)) {
            Text(label, fontFamily = PlexSans, fontWeight = FontWeight.SemiBold, fontSize = 11.5.sp, color = c.accent)
            InlineText(
                text = text,
                c = c,
                style = TextStyle(
                    fontFamily = PlexSans,
                    fontSize = 12.5.sp,
                    lineHeight = 1.55.em,
                    color = c.ink,
                ),
                onWikiClick = onWikiClick,
                danglingLinks = danglingLinks,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
    }
}

/** Inline spans for the small reader: bold, italic, code, wikilinks, tags and links. */
private const val WIKI_TAG = "wiki"

@Suppress("DEPRECATION")
@Composable
private fun InlineText(
    text: String,
    c: GroveColors,
    style: TextStyle,
    onWikiClick: (String) -> Unit,
    modifier: Modifier = Modifier,
    danglingLinks: Set<String> = emptySet(),
) {
    val annotated = remember(text, c, danglingLinks) { inline(text, c, danglingLinks) }
    ClickableText(
        text = annotated,
        modifier = modifier,
        style = style,
        onClick = { offset ->
            annotated.getStringAnnotations(WIKI_TAG, offset, offset)
                .firstOrNull()
                ?.let { onWikiClick(it.item) }
        },
    )
}

private fun inline(
    text: String,
    c: GroveColors,
    danglingLinks: Set<String> = emptySet(),
): AnnotatedString = buildAnnotatedString {
    var i = 0
    while (i < text.length) {
        when {
            text.startsWith("<u>", i) -> {
                val end = text.indexOf("</u>", i + 3)
                if (end > i) {
                    withStyle(SpanStyle(textDecoration = TextDecoration.Underline)) {
                        append(text.substring(i + 3, end))
                    }
                    i = end + 4
                } else {
                    append('<')
                    i++
                }
            }

            text.startsWith("**", i) -> {
                val end = text.indexOf("**", i + 2)
                if (end > i) {
                    withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(text.substring(i + 2, end)) }
                    i = end + 2
                } else {
                    append("**")
                    i += 2
                }
            }

            text.startsWith("`", i) -> {
                val end = text.indexOf('`', i + 1)
                if (end > i) {
                    withStyle(
                        SpanStyle(
                            fontFamily = PlexMono,
                            fontSize = 12.5.sp,
                            color = c.violet,
                            background = c.violetSoft,
                        ),
                    ) { append(text.substring(i + 1, end)) }
                    i = end + 1
                } else {
                    append('`')
                    i++
                }
            }

            text.startsWith("[[", i) -> {
                val end = text.indexOf("]]", i + 2)
                if (end > i) {
                    val target = text.substring(i + 2, end).substringBefore('|')
                    val start = length
                    val dangling = wikiTargetKey(target) in danglingLinks
                    withStyle(
                        SpanStyle(
                            color = if (dangling) c.ink3 else c.blue,
                            textDecoration = TextDecoration.Underline,
                        ),
                    ) { append(target) }
                    addStringAnnotation(WIKI_TAG, target, start, length)
                    i = end + 2
                } else {
                    append("[[")
                    i += 2
                }
            }

            text.startsWith("~~", i) -> {
                val end = text.indexOf("~~", i + 2)
                if (end > i) {
                    withStyle(SpanStyle(textDecoration = TextDecoration.LineThrough)) {
                        append(text.substring(i + 2, end))
                    }
                    i = end + 2
                } else {
                    append("~~")
                    i += 2
                }
            }

            text[i] == '#' && (i == 0 || text[i - 1].isWhitespace()) -> {
                var end = i + 1
                while (end < text.length && (text[end].isLetterOrDigit() || text[end] in "_-/")) end++
                if (end > i + 1) {
                    withStyle(SpanStyle(color = c.accent, background = c.accentSoft, fontWeight = FontWeight.Medium)) {
                        append(text.substring(i, end))
                    }
                    i = end
                } else {
                    append('#')
                    i++
                }
            }

            text[i] == '[' && !text.startsWith("[[", i) -> {
                val labelEnd = text.indexOf(']', i + 1)
                val urlStart = if (labelEnd >= 0) labelEnd + 1 else -1
                if (labelEnd > i && urlStart < text.length && text[urlStart] == '(') {
                    val urlEnd = text.indexOf(')', urlStart + 1)
                    if (urlEnd > urlStart) {
                        withStyle(SpanStyle(color = c.blue, textDecoration = TextDecoration.Underline)) {
                            append(text.substring(i + 1, labelEnd))
                        }
                        i = urlEnd + 1
                    } else {
                        append(text[i])
                        i++
                    }
                } else {
                    append(text[i])
                    i++
                }
            }

            text[i] == '*' -> {
                val end = text.indexOf('*', i + 1)
                if (end > i) {
                    withStyle(SpanStyle(fontStyle = androidx.compose.ui.text.font.FontStyle.Italic)) {
                        append(text.substring(i + 1, end))
                    }
                    i = end + 1
                } else {
                    append('*')
                    i++
                }
            }

            else -> {
                append(text[i])
                i++
            }
        }
    }
}

@Composable
internal fun NoteImage(
    target: String,
    load: suspend (String) -> MarkdownImage?,
    missingText: String? = null,
) {
    var bitmap by remember(target) { mutableStateOf<ImageBitmap?>(null) }
    var loaded by remember(target) { mutableStateOf(false) }
    LaunchedEffect(target) {
        bitmap = runCatching {
            withContext(Dispatchers.IO) {
                val image = load(target) ?: return@withContext null
                ReaderImageCache.get(image.cacheKey)?.let { return@withContext it }
                val raw = image.read() ?: return@withContext null
                decodeReaderImage(raw)?.also { ReaderImageCache.put(image.cacheKey, it) }
            }
        }.getOrNull()
        loaded = true
    }
    val image = bitmap
    if (image != null) {
        Image(
            bitmap = image,
            contentDescription = target,
            contentScale = ContentScale.FillWidth,
            modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
        )
    } else if (loaded) {
        Text(
            missingText ?: stringResource(R.string.note_image_missing, target),
            fontFamily = PlexMono,
            fontSize = 11.sp,
            color = MaterialTheme.grove.ink3,
            modifier = Modifier.padding(vertical = 6.dp),
        )
    }
}
