package com.rrajath.grove.notesfeature.ui.notes

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.caverock.androidsvg.SVG
import java.io.ByteArrayInputStream
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Where the Obsidian companion plugin caches the SVG preview of an Excalidraw
 * note: `attachments/excalidraw-previews/<note path without .excalidraw.md>.svg`.
 * Returns null for ordinary notes and for paths that escape the vault.
 */
internal fun excalidrawPreviewPath(notePath: String): String? {
    val normalized = notePath.replace('\\', '/').trimStart('/')
    if (!normalized.endsWith(".excalidraw.md", ignoreCase = true)) return null
    if (normalized.split('/').any { it == "." || it == ".." }) return null
    val stem = normalized.dropLast(".excalidraw.md".length)
    if (stem.isEmpty()) return null
    return "attachments/excalidraw-previews/$stem.svg"
}

/** True when [bytes] look like an SVG document rather than a bitmap format. */
internal fun isSvgDocument(bytes: ByteArray): Boolean {
    val head = String(bytes, 0, minOf(bytes.size, 1024), Charsets.UTF_8)
    val trimmed = head.trimStart('\uFEFF', ' ', '\t', '\r', '\n')
    return trimmed.startsWith("<svg") || (trimmed.startsWith("<?xml") && head.contains("<svg"))
}

private const val MAX_SVG_BYTES = 16 * 1024 * 1024

/**
 * Rasterises SVG bytes for the note reader. Android's BitmapFactory has no SVG
 * decoder, so Excalidraw previews (and ordinary `![[diagram.svg]]` embeds) go
 * through AndroidSVG. Returns null for unparseable or oversized documents.
 */
internal fun decodeSvgImage(bytes: ByteArray, maxPx: Int = 2048): ImageBitmap? {
    if (bytes.isEmpty() || bytes.size > MAX_SVG_BYTES) return null
    return runCatching {
        val svg = SVG.getFromInputStream(ByteArrayInputStream(bytes))
        val width = svg.documentWidth
        val height = svg.documentHeight
        if (!width.isFinite() || !height.isFinite() || width <= 0f || height <= 0f) {
            return@runCatching null
        }
        val scale = (maxPx.toFloat() / max(width, height)).coerceAtMost(1f)
        val outWidth = (width * scale).roundToInt().coerceAtLeast(1)
        val outHeight = (height * scale).roundToInt().coerceAtLeast(1)
        val bitmap = Bitmap.createBitmap(outWidth, outHeight, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.scale(outWidth / width, outHeight / height)
        svg.renderToCanvas(canvas)
        bitmap.asImageBitmap()
    }.getOrNull()
}
