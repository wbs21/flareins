package com.rrajath.grove.ui.notes

import com.flareins.engine.Engine
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Creates a new Obsidian-compatible Markdown page under the notes root and
 * returns its vault-relative path. The file name is timestamped so creating a
 * note is truly one tap; the display title comes from frontmatter/H1 and can be
 * renamed later without blocking the first keystroke.
 */
fun createNote(engine: Engine, now: LocalDateTime = LocalDateTime.now()): String {
    val stem = now.format(DateTimeFormatter.ofPattern("yyyy-MM-dd-HHmm", Locale.US))
    var path = "$stem.md"
    var suffix = 2
    while (engine.vault.exists(path)) {
        path = "$stem-$suffix.md"
        suffix++
    }
    // i18n: default note body written to disk, not UI copy
    val content = "---\ntitle: Untitled\ncreated: ${now.toLocalDate()}\n---\n\n# Untitled\n\n"
    engine.createNote(path, content)
    return path
}
