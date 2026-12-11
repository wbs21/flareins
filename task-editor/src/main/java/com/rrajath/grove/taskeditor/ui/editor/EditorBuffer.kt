package com.rrajath.grove.taskeditor.ui.editor

import com.rrajath.grove.attachlib.attach.AttachDirChange

/** Attach dir changes found by an explicit save, and what to do once the user taps OK. */
data class AttachDirNotice(
    val changes: List<AttachDirChange>,
    val then: () -> Unit,
    /** OK was tapped: files are moving. */
    val busy: Boolean = false,
)

/**
 * Where [span] (lines of [before]) sits in [after], when the change between
 * them, found as the run between their common prefix and suffix, lies wholly
 * before or after it: shifted by the line count change when before, the same
 * when after. Null when the change touched [span], so its lines aren't the ones
 * it had.
 */
fun rebaseSpanAfterWrite(before: List<String>, after: List<String>, span: IntRange): IntRange? {
    if (span.isEmpty() || span.last >= before.size) return null
    val max = minOf(before.size, after.size)
    var prefix = 0
    while (prefix < max && before[prefix] == after[prefix]) prefix++
    var suffix = 0
    while (suffix < max - prefix && before[before.size - 1 - suffix] == after[after.size - 1 - suffix]) suffix++
    if (prefix == before.size && prefix == after.size) return span
    val changedEnd = before.size - suffix // exclusive, in [before]
    val moved = when {
        changedEnd <= span.first -> span.first + (after.size - before.size)..span.last + (after.size - before.size)
        prefix > span.last -> span
        else -> return null
    }
    // The run found may not be the edit itself when lines repeat; only trust it
    // when the span's lines really are where it says.
    return moved.takeIf { it.last < after.size && after.subList(it.first, it.last + 1) == before.subList(span.first, span.last + 1) }
}

/** [patchBufferForEdit]'s result: the new buffer and the file lines it now occupies. */
data class BufferPatch(val buffer: String, val start: Int, val count: Int)

/**
 * [buffer] (a run of [oldFile]'s lines) as it reads in [newFile], where
 * [newFile] is [oldFile] with lines changed in place and, per
 * [insertions] entry (old line, count), that many lines inserted right after
 * the old line. An insertion after a buffer line lands in the buffer. [hint]
 * picks the buffer's place when its lines appear more than once. Null when the
 * buffer can't be placed.
 */
fun patchBufferForEdit(
    buffer: String,
    oldFile: List<String>,
    newFile: List<String>,
    insertions: List<Pair<Int, Int>>,
    hint: Int? = null,
): BufferPatch? {
    val lines = buffer.split("\n")
    // A trailing newline leaves an empty last element that needn't match.
    val trailing = lines.size > 1 && lines.last().isEmpty()
    val n = if (trailing) lines.size - 1 else lines.size
    fun fits(k: Int) = k >= 0 && k + n <= oldFile.size && (0 until n).all { lines[it] == oldFile[k + it] }
    val k = hint?.takeIf(::fits) ?: (0..(oldFile.size - n)).firstOrNull(::fits) ?: return null
    val start = k + insertions.filter { (at, _) -> at < k }.sumOf { it.second }
    val count = n + insertions.filter { (at, _) -> at in k until k + n }.sumOf { it.second }
    if (start + count > newFile.size) return null
    val out = newFile.subList(start, start + count).joinToString("\n")
    return BufferPatch(if (trailing) out + "\n" else out, start, count)
}

/** The [lines] [span] covers; empty for an empty span. */
internal fun linesIn(lines: List<String>, span: IntRange): List<String> =
    if (span.isEmpty()) emptyList() else lines.subList(span.first, span.last + 1)
