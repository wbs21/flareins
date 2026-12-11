// i18n: note content written to disk, not UI copy
package com.rrajath.grove.share

import com.flareins.engine.Engine
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Saves content shared from another app as a new Markdown note.
 *
 * FlareIns keeps tasks and notes separate: a share never touches `tasks.org` or
 * any Org file. It creates one page under the notes vault, with the shared
 * subject (or the first line of shared text) as its H1 title.
 */
// i18n: note content written to disk, not UI copy
object ShareToNotes {

    /** A short, single-line title suitable for a Markdown H1. */
    fun titleFor(subject: String?, text: String): String {
        val fromSubject = subject?.trim()?.lineSequence()?.firstOrNull()?.trim().orEmpty()
        val fromText = text.lineSequence()
            .map { it.trim() }
            .firstOrNull { it.isNotEmpty() }
            ?.removePrefix("#")
            ?.trim()
            .orEmpty()
        val raw = fromSubject.ifEmpty { fromText }.ifEmpty { "Shared note" }
        return raw.take(80).trim().ifEmpty { "Shared note" }
    }

    /**
     * Creates the note and returns its vault-relative path. [now] is injectable
     * for deterministic tests; the timestamp keeps rapid shares from colliding
     * while the display title still comes from the H1.
     */
    fun save(
        engine: Engine,
        subject: String?,
        text: String,
        now: LocalDateTime = LocalDateTime.now(),
        directory: String = "",
    ): String {
        val title = titleFor(subject, text)
        val body = text.trim()
        val content = buildString {
            append("---\n")
            append("created: ").append(now.toLocalDate()).append('\n')
            append("---\n\n")
            append("# ").append(title).append("\n\n")
            if (body.isNotEmpty()) append(body).append('\n')
        }
        val stem = now.format(DateTimeFormatter.ofPattern("yyyy-MM-dd-HHmmss", Locale.US))
        val prefix = directory.trim('/').let { if (it.isEmpty()) "" else "$it/" }
        var path = "$prefix$stem-shared.md"
        var suffix = 2
        while (!engine.createNoteIfAbsent(path, content)) {
            path = "$prefix$stem-shared-$suffix.md"
            suffix++
        }
        return path
    }
}
