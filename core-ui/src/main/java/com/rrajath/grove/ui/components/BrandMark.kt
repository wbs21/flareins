package com.rrajath.grove.coreui.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.rrajath.grove.coreui.ui.theme.grove

/** Relative widths of the four note lines, longest first. */
private val NoteLineWidths = floatArrayOf(1f, 0.875f, 0.58f, 0.50f)

/**
 * The FlareIns note-lines F mark: two long upper bars and two short lower bars,
 * reading as lines of text in a note and as an abstract F. Centered in a
 * squircle tile, with the same geometry as the launcher icon.
 */
@Composable
fun BrandMark(
    tileSize: Dp,
    modifier: Modifier = Modifier,
    tileColor: Color = MaterialTheme.grove.accentSoft,
    barColor: Color = MaterialTheme.grove.accent,
    cornerFraction: Float = 0.27f,
) {
    Box(
        modifier = modifier
            .size(tileSize)
            .clip(RoundedCornerShape(tileSize * cornerFraction))
            .background(tileColor),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(tileSize * 0.53f)) {
            drawNoteLines(barColor)
        }
    }
}

/**
 * The bare note-lines mark with no tile or border behind it: the same geometry
 * as [BrandMark], filling a [size] box. Used for empty states and anywhere the
 * mark should read as an inline glyph rather than an app icon.
 */
@Composable
fun BrandMarkGlyph(
    size: Dp,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.grove.accent,
) {
    Canvas(modifier.size(size)) {
        drawNoteLines(color)
    }
}

private fun DrawScope.drawNoteLines(color: Color) {
    val barHeight = size.height * 0.16f
    val gap = (size.height - barHeight * NoteLineWidths.size) / (NoteLineWidths.size - 1)
    val radius = CornerRadius(barHeight / 2f)
    NoteLineWidths.forEachIndexed { index, widthFraction ->
        drawRoundRect(
            color = color,
            topLeft = Offset(0f, index * (barHeight + gap)),
            size = Size(size.width * widthFraction, barHeight),
            cornerRadius = radius,
        )
    }
}
