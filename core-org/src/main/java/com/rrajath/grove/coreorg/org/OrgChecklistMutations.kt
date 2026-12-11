// i18n: org syntax written to .org files, never translate
package com.rrajath.grove.coreorg.org

import kotlin.math.roundToInt

/** Checkbox toggles and statistics-cookie refresh, split out of [OrgMutations]. */
internal object OrgChecklistMutations {

    private val CHECKBOX_LINE = Regex("""^(\s*(?:[-+]|\d+[.)])\s+)\[([ Xx-])\](.*)$""")

    /**
     * Read mode: tap a checklist item's box to toggle it done. `[X]` → `[ ]`;
     * anything else (`[ ]`, `[-]`) → `[X]`. [lineIndex] is absolute into
     * [doc.lines]: the caller resolves a [BlockParser.ListItem]'s body-relative
     * `line` against the owning headline's `bodyStart` first. Returns null when
     * the line isn't a checkbox list item.
     */
    fun toggleCheckboxDone(doc: OrgDocument, lineIndex: Int): String? =
        setCheckboxMark(doc, lineIndex) { current -> if (current == 'X') ' ' else 'X' }

    /**
     * Read mode: long-press a checklist item's box to toggle it in-progress.
     * `[-]` → `[ ]`; anything else (`[ ]`, `[X]`) → `[-]`. Same line-index and
     * parent-cookie semantics as [toggleCheckboxDone].
     */
    fun toggleCheckboxProgress(doc: OrgDocument, lineIndex: Int): String? =
        setCheckboxMark(doc, lineIndex) { current -> if (current == '-') ' ' else '-' }

    /**
     * Rewrites the checkbox mark on [lineIndex] to `next(currentMark)` (a lowercase
     * `x` is normalized to `X` before [next] sees it). Also refreshes the immediate
     * parent's statistics cookie and, if the parent is itself a checkbox item,
     * checks/unchecks it to match whether all of its direct children are now done;
     * see [updateParentCookie]. Returns null when the line isn't a checkbox list item.
     */
    private fun setCheckboxMark(doc: OrgDocument, lineIndex: Int, next: (Char) -> Char): String? {
        if (lineIndex !in doc.lines.indices) return null
        val m = CHECKBOX_LINE.matchEntire(doc.lines[lineIndex]) ?: return null
        val (prefix, mark, rest) = m.destructured
        val current = if (mark == "x") 'X' else mark.first()
        val lines = doc.lines.toMutableList()
        lines[lineIndex] = "$prefix[${next(current)}]$rest"
        updateParentCookie(lines, lineIndex)
        return lines.joinToString("\n")
    }

    private val LIST_ITEM_LINE = Regex("""^(\s*)(?:[-+]|\d+[.)])\s+(?:\[([ Xx-])\]\s+)?(.*)$""")
    private val FRACTION_COOKIE = Regex("""\[\d*/\d*\]""")
    private val PERCENT_COOKIE = Regex("""\[\d*%\]""")

    /**
     * Statistics cookies (org's `[/]`, `[x/y]`, `[%]`) on a parent item
     * summarize the checkbox state of its direct children: only refreshes a
     * cookie that's already present in the parent's text (org never invents
     * one) and only counts the shallowest indent level right under the
     * parent, so a nested sub-list with its own cookie isn't double-counted
     * into the outer one. Independently, when the parent is itself a
     * checkbox item, completing (or un-completing) all of its direct
     * children checks/unchecks the parent's own box too, same treatment as
     * any other checklist item finishing. This only ever touches the
     * immediate parent, not further ancestors.
     */
    private fun updateParentCookie(lines: MutableList<String>, toggledIndex: Int) {
        val toggled = LIST_ITEM_LINE.matchEntire(lines[toggledIndex]) ?: return
        val itemIndent = toggled.groupValues[1].length

        var parentIndex = -1
        for (i in toggledIndex - 1 downTo 0) {
            val m = LIST_ITEM_LINE.matchEntire(lines[i]) ?: break
            if (m.groupValues[1].length < itemIndent) {
                parentIndex = i
                break
            }
        }
        if (parentIndex == -1) return
        val parentMatch = LIST_ITEM_LINE.matchEntire(lines[parentIndex])!!
        val parentIndent = parentMatch.groupValues[1].length

        data class Child(val indent: Int, val checkbox: Char?)
        val below = mutableListOf<Child>()
        var i = parentIndex + 1
        while (i < lines.size) {
            val m = LIST_ITEM_LINE.matchEntire(lines[i]) ?: break
            val indent = m.groupValues[1].length
            if (indent <= parentIndent) break
            below.add(Child(indent, m.groupValues[2].firstOrNull()))
            i++
        }
        val directIndent = below.minOfOrNull { it.indent } ?: return
        val direct = below.filter { it.indent == directIndent && it.checkbox != null }
        if (direct.isEmpty()) return
        val total = direct.size
        val done = direct.count { it.checkbox == 'X' || it.checkbox == 'x' }

        val textRange = parentMatch.groups[3]!!.range
        val text = parentMatch.groupValues[3]
        val newText = FRACTION_COOKIE.find(text)?.let { text.replaceRange(it.range, "[$done/$total]") }
            ?: PERCENT_COOKIE.find(text)?.let {
                val pct = (done * 100.0 / total).roundToInt()
                text.replaceRange(it.range, "[$pct%]")
            }
        if (newText != null) {
            lines[parentIndex] = lines[parentIndex].replaceRange(textRange, newText)
        }

        val parentCheckbox = parentMatch.groups[2]
        if (parentCheckbox != null) {
            val newMark = if (done == total) "X" else " "
            lines[parentIndex] = lines[parentIndex].replaceRange(parentCheckbox.range, newMark)
        }
    }
}
