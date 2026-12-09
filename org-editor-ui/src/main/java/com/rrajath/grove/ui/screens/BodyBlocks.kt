package com.rrajath.grove.orgeditorui.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.rrajath.grove.coreorg.org.BlockParser
import com.rrajath.grove.coreorg.org.OrgBlock
import com.rrajath.grove.coreui.ui.components.CollapsibleBlockSection
import com.rrajath.grove.coreui.ui.components.blockWordWraps
import com.rrajath.grove.attachlib.attach.ParagraphSegment
import com.rrajath.grove.attachlib.attach.attrOrgWidth
import com.rrajath.grove.attachlib.attach.hasImageLink
import com.rrajath.grove.attachlib.attach.isAttrOnlyRun
import com.rrajath.grove.attachlib.attach.splitParagraphAtImages
import com.rrajath.grove.attachui.ui.attach.AttachmentImage
import com.rrajath.grove.attachui.ui.attach.LocalAttachmentRender
import com.rrajath.grove.attachui.ui.attach.chipLinksIn
import com.rrajath.grove.attachui.ui.attach.fileNotFoundMessage
import com.rrajath.grove.attachui.ui.attach.rememberChipRun
import com.rrajath.grove.coreui.ui.components.OrgTableView
import com.rrajath.grove.coreui.ui.components.annotateOrgInline
import com.rrajath.grove.coreui.ui.components.doubleTapToEdit
import com.rrajath.grove.coreui.ui.components.linkPressHandler
import com.rrajath.grove.coreui.ui.components.orgInlineLinks
import com.rrajath.grove.coreui.ui.components.orgInlineStartsRtl
import com.rrajath.grove.coreui.ui.theme.PlexSerif
import com.rrajath.grove.coreui.ui.theme.grove

/** Text that renders org inline markup and hands link taps/long-presses to [onOpenLink]/[onLinkLongPress]. */
@Composable
fun OrgText(
    text: String,
    onOpenLink: (String) -> Unit,
    onLinkLongPress: (String, Offset, LayoutCoordinates) -> Unit,
    modifier: Modifier = Modifier,
    style: TextStyle = TextStyle.Default,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Clip,
    /** Double-tap anywhere in this run switches to edit mode. Word-selection
     * via long-press, and link taps, are unaffected (see [doubleTapToEdit]). */
    onDoubleTapAt: (() -> Unit)? = null,
    /** Draw local-file links as 1d attachment chips when [LocalAttachmentRender] is provided (note bodies). */
    attachmentChips: Boolean = false,
) {
    val c = MaterialTheme.grove
    val render = if (attachmentChips) LocalAttachmentRender.current else null
    val chips = remember(text, render != null) { if (render != null) chipLinksIn(text) else emptyList() }
    val chipRun = if (render != null && chips.isNotEmpty()) rememberChipRun(chips, render) else null
    val annotated = remember(text, c, onOpenLink, chips) {
        annotateOrgInline(text, c, onOpenLink, inlineIds = chips.associate { it.range to it.id })
    }
    val links = remember(text, chips) {
        val plain = orgInlineLinks(text)
        if (chips.isEmpty()) {
            plain
        } else {
            // orgInlineLinks and chipLinksIn walk the same tokens in order, so the
            // nth chip is the nth link whose target it shares; placeholders are
            // numbered in text order.
            val chipTargets = ArrayDeque(chips.map { it.rawTarget })
            var placeholder = 0
            plain.map { link ->
                if (chipTargets.firstOrNull() == link.target) {
                    chipTargets.removeFirst()
                    link.copy(placeholder = placeholder++)
                } else {
                    link
                }
            }
        }
    }
    // A missing chip's tap toasts instead of opening.
    val chipRes = LocalResources.current
    val onTapLink: (String) -> Unit = remember(onOpenLink, chips, chipRun?.missing, render, chipRes) {
        { target ->
            val chip = chips.firstOrNull { it.rawTarget == target }
            if (chip != null && render != null && chipRun?.missing?.get(chip.id) == true) {
                render.toast(fileNotFoundMessage(chipRes, chip.link.fileName))
            } else {
                onOpenLink(target)
            }
        }
    }
    // Compose's unspecified direction is the layout direction (LTR), not the
    // content's; Content picks each line's direction from its first strong
    // character, so a Persian line reads right-to-left and aligns right.
    val directedStyle = remember(style) {
        if (style.textDirection == TextDirection.Unspecified) style.copy(textDirection = TextDirection.Content) else style
    }
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    var textCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }

    // Wrapper to pass text's coordinates to the long-press handler
    val wrappedOnLongPress: (String, Offset) -> Unit = { target, textLocalPos ->
        textCoords?.let { onLinkLongPress(target, textLocalPos, it) }
    }

    Text(
        annotated,
        style = directedStyle,
        maxLines = maxLines,
        overflow = overflow,
        inlineContent = chipRun?.inlineContent ?: emptyMap(),
        onTextLayout = { layout = it },
        modifier = modifier
            // Only the long-press menu reads textCoords, and only when there's a link to act
            // on; skip the per-run positioned callback otherwise (it fires every visible run
            // every LazyColumn scroll frame).
            .then(if (links.isNotEmpty()) Modifier.onGloballyPositioned { textCoords = it } else Modifier)
            .doubleTapToEdit(
                layoutResult = { layout },
                links = links,
                enabled = onDoubleTapAt != null,
                onDoubleTap = { onDoubleTapAt?.invoke() },
            )
            .linkPressHandler(
                links = links,
                layoutResult = { layout },
                onTap = onTapLink,
                onLongPress = wrappedOnLongPress,
            ),
    )
}

/**
 * Per-item ordinal (1-based) for a [OrgBlock.ListBlock]'s ordered items, so a
 * numbered sub-list nested under a bullet restarts at 1 instead of counting
 * through the whole flat [items] list. Counting resets whenever a shallower
 * item is seen (closing the sub-list) or a bullet appears at the same indent
 * (breaking the numbered run); unordered items get 0 (unused by the caller).
 */
private fun orderedListOrdinals(items: List<OrgBlock.ListItem>): IntArray {
    val ordinals = IntArray(items.size)
    val counts = mutableMapOf<Int, Int>()
    for ((idx, item) in items.withIndex()) {
        counts.keys.filter { it > item.indent }.forEach { counts.remove(it) }
        if (item.ordered) {
            val next = (counts[item.indent] ?: 0) + 1
            counts[item.indent] = next
            ordinals[idx] = next
        } else {
            counts.remove(item.indent)
        }
    }
    return ordinals
}

/**
 * Index of each `#+ATTR_*`-only keyword run that sits directly above (no blank
 * line) a paragraph opening with an image link, mapped to its `#+ATTR_ORG`
 * width (null when it has none). Those runs belong to the image.
 */
fun imageAttrRuns(blocks: List<OrgBlock>): Map<Int, Int?> {
    val out = mutableMapOf<Int, Int?>()
    for (i in 0 until blocks.size - 1) {
        val run = blocks[i] as? OrgBlock.Block ?: continue
        val para = blocks[i + 1] as? OrgBlock.Paragraph ?: continue
        if (!run.keywordRun || !isAttrOnlyRun(run.contentLines)) continue
        if (para.startLine != run.startLine + run.contentLines.size) continue
        if (splitParagraphAtImages(para.lines).firstOrNull() !is ParagraphSegment.Image) continue
        out[i] = attrOrgWidth(run.contentLines)
    }
    return out
}

@Composable
fun BodyBlocks(
    bodyLines: List<String>,
    /** Absolute doc line of `bodyLines[0]`, to resolve a [OrgBlock.ListItem]'s body-relative `line`. */
    lineOffset: Int,
    /** Toggle a checklist box: `longPress` false = tap (done), true = long-press (in-progress). */
    onToggleCheckbox: (line: Int, longPress: Boolean) -> Unit,
    openTarget: (String) -> Unit,
    onLinkLongPress: (String, Offset, LayoutCoordinates) -> Unit,
    onEditAt: () -> Unit,
    /** Double-tap on a `#+BEGIN_x` block body; arg is the absolute doc line of its first line. */
    onOpenBlock: (Int) -> Unit = {},
    /** Optional reveal state to scroll to and briefly highlight one body line. */
    reveal: BodyLineRevealState? = null,
) {
    val c = MaterialTheme.grove
    val haptics = LocalHapticFeedback.current
    // Hoisted so paragraph/list-item text doesn't allocate a fresh TextStyle per row per
    // recomposition.
    val paragraphStyle = remember(c) { TextStyle(fontFamily = PlexSerif, fontSize = 16.sp, lineHeight = 1.65.em, color = c.ink) }
    val listItemStyleActive = remember(c) {
        TextStyle(
            fontFamily = PlexSerif, fontSize = 16.sp,
            lineHeight = 1.55.em, color = c.ink,
            lineHeightStyle = LineHeightStyle(
                alignment = LineHeightStyle.Alignment.Center,
                trim = LineHeightStyle.Trim.None,
            ),
        )
    }
    val listItemStyleDone = remember(c) {
        TextStyle(
            fontFamily = PlexSerif, fontSize = 16.sp,
            lineHeight = 1.55.em, color = c.ink3,
            lineHeightStyle = LineHeightStyle(
                alignment = LineHeightStyle.Alignment.Center,
                trim = LineHeightStyle.Trim.None,
            ),
        )
    }
    val blocks = remember(bodyLines) { BlockParser.parse(bodyLines) }
    // Per-block expand state, keyed by the block's body-relative start line.
    // `#+BEGIN` blocks open expanded (unlike the collapsed-by-default metadata
    // drawers): their content is note content. A standalone keyword run is
    // metadata, so it opens collapsed.
    val blockExpanded = remember(bodyLines) { mutableStateMapOf<Int, Boolean>() }

    val attachments = LocalAttachmentRender.current
    // With attachments on, an `#+ATTR_*`-only keyword run directly above a
    // paragraph that opens with an image is that image's metadata: it gives the
    // image its `:width` and isn't drawn (tech design 7.1).
    val imageAttrs = remember(blocks, attachments != null) {
        if (attachments == null) emptyMap() else imageAttrRuns(blocks)
    }

    blocks.forEachIndexed { blockIdx, block ->
        if (blockIdx in imageAttrs.keys) return@forEachIndexed
        when (block) {
            is OrgBlock.Paragraph -> {
                val segments = remember(block, attachments != null, imageAttrs) {
                    if (attachments == null || block.lines.none(::hasImageLink)) {
                        null
                    } else {
                        splitParagraphAtImages(block.lines, imageAttrs.entries.firstOrNull { it.key == blockIdx - 1 }?.value)
                    }
                }
                if (segments == null || attachments == null) {
                    // Each source line in the paragraph keeps its own visual line
                    // (join with "\n", not " "): a single newline in edit mode is a
                    // line break in read mode too. A blank line already separates
                    // paragraphs upstream in BlockParser. Full width so each line can
                    // align to its own direction: text direction is picked per line
                    // from its first strong character, so an RTL line sits on the right.
                    val paraRange = block.startLine until (block.startLine + block.lines.size)
                    if (reveal != null && reveal.wantsIn(paraRange)) {
                        val relIdx = reveal.targetLine!! - block.startLine
                        Column(Modifier.fillMaxWidth()) {
                            if (relIdx > 0) {
                                OrgText(
                                    block.lines.subList(0, relIdx).joinToString("\n") { it.trim() },
                                    onOpenLink = openTarget, onLinkLongPress = onLinkLongPress,
                                    onDoubleTapAt = onEditAt,
                                    style = paragraphStyle,
                                    modifier = Modifier.fillMaxWidth(),
                                    attachmentChips = true,
                                )
                            }
                            OrgText(
                                block.lines[relIdx].trim(),
                                onOpenLink = openTarget, onLinkLongPress = onLinkLongPress,
                                onDoubleTapAt = onEditAt,
                                style = paragraphStyle,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .bodyLineRevealAnchor(reveal, isTarget = true),
                                attachmentChips = true,
                            )
                            if (relIdx < block.lines.lastIndex) {
                                OrgText(
                                    block.lines.subList(relIdx + 1, block.lines.size).joinToString("\n") { it.trim() },
                                    onOpenLink = openTarget, onLinkLongPress = onLinkLongPress,
                                    onDoubleTapAt = onEditAt,
                                    style = paragraphStyle,
                                    modifier = Modifier.fillMaxWidth(),
                                    attachmentChips = true,
                                )
                            }
                        }
                    } else {
                        OrgText(
                            block.lines.joinToString("\n") { it.trim() },
                            onOpenLink = openTarget, onLinkLongPress = onLinkLongPress,
                            onDoubleTapAt = onEditAt,
                            style = paragraphStyle,
                            modifier = Modifier.fillMaxWidth(),
                            attachmentChips = true,
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                } else {
                    segments.forEach { seg ->
                        when (seg) {
                            is ParagraphSegment.Text -> {
                                val relTarget = reveal?.targetLine?.let { it - block.startLine }
                                val matchPositions = if (relTarget != null && seg.lineIndices.isNotEmpty()) {
                                    seg.lineIndices.indices.filter { seg.lineIndices[it] == relTarget }
                                } else {
                                    emptyList()
                                }
                                if (reveal != null && matchPositions.isNotEmpty()) {
                                    val firstMatch = matchPositions.first()
                                    val lastMatch = matchPositions.last()
                                    Column(Modifier.fillMaxWidth()) {
                                        if (firstMatch > 0) {
                                            OrgText(
                                                seg.lines.subList(0, firstMatch).joinToString("\n"),
                                                onOpenLink = openTarget, onLinkLongPress = onLinkLongPress,
                                                onDoubleTapAt = onEditAt,
                                                style = paragraphStyle,
                                                modifier = Modifier.fillMaxWidth(),
                                                attachmentChips = true,
                                            )
                                        }
                                        OrgText(
                                            seg.lines.subList(firstMatch, lastMatch + 1).joinToString("\n"),
                                            onOpenLink = openTarget, onLinkLongPress = onLinkLongPress,
                                            onDoubleTapAt = onEditAt,
                                            style = paragraphStyle,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .bodyLineRevealAnchor(reveal, isTarget = true),
                                            attachmentChips = true,
                                        )
                                        if (lastMatch < seg.lines.lastIndex) {
                                            OrgText(
                                                seg.lines.subList(lastMatch + 1, seg.lines.size).joinToString("\n"),
                                                onOpenLink = openTarget, onLinkLongPress = onLinkLongPress,
                                                onDoubleTapAt = onEditAt,
                                                style = paragraphStyle,
                                                modifier = Modifier.fillMaxWidth(),
                                                attachmentChips = true,
                                            )
                                        }
                                    }
                                } else {
                                    OrgText(
                                        seg.lines.joinToString("\n"),
                                        onOpenLink = openTarget, onLinkLongPress = onLinkLongPress,
                                        onDoubleTapAt = onEditAt,
                                        style = paragraphStyle,
                                        modifier = Modifier.fillMaxWidth(),
                                        attachmentChips = true,
                                    )
                                }
                                Spacer(Modifier.height(12.dp))
                            }
                            is ParagraphSegment.Image -> {
                                val isTargetImage = reveal?.wants(block.startLine + seg.line) == true
                                Box(Modifier.bodyLineRevealAnchor(reveal, isTarget = isTargetImage)) {
                                    AttachmentImage(
                                        link = seg.link,
                                        rawTarget = seg.rawTarget,
                                        docLine = lineOffset + block.startLine + seg.line,
                                        widthAttr = seg.widthAttr,
                                        render = attachments,
                                        onDoubleTap = onEditAt,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            is OrgBlock.ListBlock -> {
                val ordinals = remember(block) { orderedListOrdinals(block.items) }
                Column {
                    block.items.forEachIndexed { i, item ->
                        val done = item.checkbox == 'X' || item.checkbox == 'x'
                        // An RTL item mirrors its row: marker and indent on the right.
                        val rtl = remember(item.text) { orgInlineStartsRtl(item.text) }
                        CompositionLocalProvider(LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .padding(vertical = 2.dp)
                                .padding(start = (8 + item.indent * 20).dp)
                                .bodyLineRevealAnchor(reveal, isTarget = reveal?.wantsIn(item.line..item.endLine) == true),
                            verticalAlignment = Alignment.Top,
                        ) {
                            // Sized to the first line's box (16sp * 1.55 line-height
                            // below = 24.8sp ≈ 25dp) so the glyph centers against just
                            // that line, not the full (possibly multi-line) height of
                            // the item text. Requires the text's LineHeightStyle to be
                            // Center + Trim.None (set below) so the first line really is
                            // 24.8sp tall with the glyph centered in it — otherwise the
                            // default trim collapses the first line and the marker sits
                            // low. Bullets/checkboxes are drawn on a Canvas rather than
                            // as Unicode glyphs: PlexSerif has no •/☐/☑/◧ glyphs, so
                            // those fall back to a different font whose vertical metrics
                            // don't match PlexSerif's, throwing off the centering above.
                            Box(
                                Modifier.width(20.dp).height(25.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                val markColor = if (done) c.ink3 else c.ink2
                                when {
                                    item.checkbox != null -> {
                                        Canvas(
                                            Modifier
                                                .size(18.dp)
                                                .clip(RoundedCornerShape(4.dp))
                                                // Tap toggles done; long-press toggles in-progress.
                                                // Own haptic on long-press (hence hapticFeedbackEnabled
                                                // = false), so the buzz lands whatever combinedClickable's
                                                // default does in a future version.
                                                .combinedClickable(
                                                    hapticFeedbackEnabled = false,
                                                    onClick = { onToggleCheckbox(lineOffset + item.line, false) },
                                                    onLongClick = {
                                                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                        onToggleCheckbox(lineOffset + item.line, true)
                                                    },
                                                )
                                                .padding(1.dp),
                                        ) {
                                            val stroke = 1.5.dp.toPx()
                                            val corner = CornerRadius(3.dp.toPx())
                                            when (item.checkbox) {
                                                'X', 'x' -> {
                                                    drawRoundRect(color = markColor, cornerRadius = corner)
                                                    val check = Path().apply {
                                                        moveTo(size.width * 0.22f, size.height * 0.52f)
                                                        lineTo(size.width * 0.42f, size.height * 0.72f)
                                                        lineTo(size.width * 0.78f, size.height * 0.28f)
                                                    }
                                                    drawPath(
                                                        check,
                                                        color = c.bg,
                                                        style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round),
                                                    )
                                                }
                                                '-' -> {
                                                    drawRoundRect(color = markColor, cornerRadius = corner, style = Stroke(width = stroke))
                                                    drawLine(
                                                        color = markColor,
                                                        start = Offset(size.width * 0.25f, size.height / 2f),
                                                        end = Offset(size.width * 0.75f, size.height / 2f),
                                                        strokeWidth = stroke,
                                                        cap = StrokeCap.Round,
                                                    )
                                                }
                                                else -> {
                                                    drawRoundRect(color = markColor, cornerRadius = corner, style = Stroke(width = stroke))
                                                }
                                            }
                                        }
                                    }
                                    item.ordered -> {
                                        Text("${ordinals[i]}.", fontFamily = PlexSerif, fontSize = 16.sp, color = markColor)
                                    }
                                    else -> {
                                        Canvas(Modifier.size(6.dp)) { drawCircle(color = markColor) }
                                    }
                                }
                            }
                            Spacer(Modifier.width(8.dp))
                            OrgText(
                                item.text,
                                onOpenLink = openTarget, onLinkLongPress = onLinkLongPress,
                                onDoubleTapAt = onEditAt,
                                style = if (done) listItemStyleDone else listItemStyleActive,
                                modifier = Modifier.weight(1f),
                                attachmentChips = true,
                            )
                        }
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
            }

            is OrgBlock.Block -> {
                // `#+BEGIN` blocks open expanded (their content is note content);
                // a standalone keyword run opens collapsed, like a metadata drawer.
                // Auto-expand a collapsed block when the search-revealed line is inside it.
                val blockHasTarget = reveal?.targetLine?.let { blockContainsBodyLine(block, it) } == true
                val expanded = blockExpanded[block.startLine] ?: (!block.keywordRun || blockHasTarget)
                val affIdx = reveal?.targetLine?.let { blockAffiliatedIndex(block, it) }
                val contentIdx = reveal?.targetLine?.let { blockContentIndex(block, it) }
                val wholeBlockTarget = blockHasTarget && affIdx == null && contentIdx == null
                CollapsibleBlockSection(
                    label = block.kind,
                    trailingLabel = block.language,
                    affiliated = block.affiliated,
                    contentLines = block.contentLines,
                    expanded = expanded,
                    onToggle = { blockExpanded[block.startLine] = !expanded },
                    modifier = Modifier.bodyLineRevealAnchor(reveal, isTarget = wholeBlockTarget),
                    onDoubleTap = { onOpenBlock(lineOffset + block.startLine) },
                    wordWrap = blockWordWraps(block.kind, block.keywordRun),
                    highlightAffiliatedIndex = affIdx,
                    highlightContentIndex = contentIdx,
                    highlightProgress = { if (reveal?.active == true) reveal.highlight.value else 0f },
                    onHighlightPositioned = if (affIdx != null || contentIdx != null) {
                        { reveal?.targetCoords = it }
                    } else {
                        null
                    },
                )
                Spacer(Modifier.height(12.dp))
            }

            is OrgBlock.Table -> {
                val tableSourceLine = reveal?.targetLine?.let {
                    (it - block.startLine).takeIf { rel -> rel in block.lines.indices }
                }
                OrgTableView(
                    block.lines,
                    onDoubleTap = onEditAt,
                    highlightSourceLine = tableSourceLine,
                    highlightProgress = { if (reveal?.active == true) reveal.highlight.value else 0f },
                    onHighlightPositioned = if (tableSourceLine != null) {
                        { reveal?.targetCoords = it }
                    } else {
                        null
                    },
                )
                Spacer(Modifier.height(12.dp))
            }
        }
    }
}
