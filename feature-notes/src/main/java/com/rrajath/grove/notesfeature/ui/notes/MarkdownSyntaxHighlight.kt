package com.rrajath.grove.notesfeature.ui.notes

import androidx.compose.foundation.text.input.OutputTransformation
import androidx.compose.foundation.text.input.TextFieldBuffer
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import com.rrajath.grove.coreui.ui.theme.GroveColors
import com.rrajath.grove.coreui.ui.theme.starColor

/**
 * Highlight-only colouring for the Markdown source editor. Like the org editor's
 * transformation it never changes a character (except optional display-only
 * trailing blank lines), so offsets stay 1:1 and the cursor needs no mapping.
 */
class MarkdownSyntaxHighlight(
    private val colors: GroveColors,
    private val trailingBlankLines: Int = 0,
) : OutputTransformation {

    private data class LineSpan(val style: SpanStyle, val start: Int, val end: Int)

    private var lineCache = HashMap<String, List<LineSpan>>()

    override fun TextFieldBuffer.transformOutput() {
        val next = HashMap<String, List<LineSpan>>()
        var lineStart = 0
        for (line in toString().split('\n')) {
            val spans = next[line] ?: lineCache[line] ?: styleLine(line)
            next[line] = spans
            for (span in spans) {
                addStyle(span.style, lineStart + span.start, lineStart + span.end)
            }
            lineStart += line.length + 1
        }
        lineCache = next
        if (trailingBlankLines > 0) append("\n".repeat(trailingBlankLines))
    }

    private fun styleLine(line: String): List<LineSpan> {
        val spans = mutableListOf<LineSpan>()
        val heading = HEADING.matchEntire(line)
        when {
            heading != null -> {
                val hashes = heading.groupValues[1]
                spans += LineSpan(
                    SpanStyle(color = colors.starColor(hashes.length), fontWeight = FontWeight.SemiBold),
                    0,
                    hashes.length,
                )
                spans += LineSpan(
                    SpanStyle(color = colors.ink, fontWeight = FontWeight.SemiBold),
                    hashes.length + 1,
                    line.length,
                )
            }
            FENCE.matches(line) || line.trim() == "---" -> {
                spans += LineSpan(SpanStyle(color = colors.synProp), 0, line.length)
                return spans
            }
            line.isBlank() -> return spans
        }
        TASK.matchEntire(line)?.let { task ->
            val prefix = task.groupValues[1].length
            val done = task.groupValues[2].equals("x", ignoreCase = true)
            spans += LineSpan(
                SpanStyle(color = if (done) colors.synDone else colors.synTodo),
                0,
                prefix,
            )
            spans += LineSpan(
                SpanStyle(
                    color = if (done) colors.ink3 else colors.ink,
                    textDecoration = if (done) TextDecoration.LineThrough else null,
                ),
                prefix,
                line.length,
            )
        } ?: BULLET.find(line)?.let { bullet ->
            spans += LineSpan(SpanStyle(color = colors.synStar), bullet.range.first, bullet.range.last + 1)
        }
        QUOTE.find(line)?.let { quote ->
            spans += LineSpan(SpanStyle(color = colors.synKw), quote.range.first, quote.range.last + 1)
        }
        spans += inlineSpans(line)
        for (tag in TAG.findAll(line)) {
            spans += LineSpan(SpanStyle(color = colors.synTag), tag.range.first, tag.range.last + 1)
        }
        return spans
    }

    private fun inlineSpans(line: String): List<LineSpan> {
        val spans = mutableListOf<LineSpan>()
        for (match in CODE.findAll(line)) {
            spans += LineSpan(
                SpanStyle(color = colors.accent, background = colors.surface2),
                match.range.first,
                match.range.last + 1,
            )
        }
        for (match in WIKILINK.findAll(line)) {
            spans += LineSpan(
                SpanStyle(color = colors.synLink, textDecoration = TextDecoration.Underline),
                match.range.first,
                match.range.last + 1,
            )
        }
        for (match in MDLINK.findAll(line)) {
            spans += LineSpan(
                SpanStyle(color = colors.synLink, textDecoration = TextDecoration.Underline),
                match.range.first,
                match.range.last + 1,
            )
        }
        for (match in BOLD.findAll(line)) {
            spans += LineSpan(
                SpanStyle(color = colors.synTag, fontWeight = FontWeight.SemiBold),
                match.range.first,
                match.range.last + 1,
            )
        }
        for (match in ITALIC.findAll(line)) {
            spans += LineSpan(
                SpanStyle(color = colors.green, fontStyle = FontStyle.Italic),
                match.range.first,
                match.range.last + 1,
            )
        }
        for (match in STRIKE.findAll(line)) {
            spans += LineSpan(
                SpanStyle(textDecoration = TextDecoration.LineThrough),
                match.range.first,
                match.range.last + 1,
            )
        }
        return spans
    }

    private companion object {
        val HEADING = Regex("""^(#{1,6})\s+(.*)$""")
        val FENCE = Regex("""^\s*(```|~~~).*$""")
        val TASK = Regex("""^(\s*[-*+]\s+\[[ xX]\]\s+)(.*)$""")
        val BULLET = Regex("""^\s{0,3}([-*+]|\d+[.)])\s""")
        val QUOTE = Regex("""^\s{0,3}>+\s?""")
        val CODE = Regex("""`[^`\n]+`""")
        val WIKILINK = Regex("""!?\[\[[^\]\n]+]]""")
        val MDLINK = Regex("""\[[^\]\n]*]\([^)\n]*\)""")
        val BOLD = Regex("""(\*\*|__)(?=\S).+?(?<=\S)\1""")
        val ITALIC = Regex("""(?<![*_])([*_])(?![*_])(?=\S).+?(?<=\S)\1(?![*_])""")
        val STRIKE = Regex("""~~(?=\S).+?(?<=\S)~~""")
        val TAG = Regex("""(?<!\S)#[\p{L}\p{N}_/@-]+""")
    }
}
