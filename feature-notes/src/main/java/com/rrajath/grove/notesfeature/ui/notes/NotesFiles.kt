package com.rrajath.grove.notesfeature.ui.notes

import com.flareins.engine.Engine
import com.flareins.engine.Frontmatter
import com.flareins.engine.NoteQuery
import com.flareins.engine.NoteSummary
import com.flareins.engine.NoteSort
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Creates a new Obsidian-compatible Markdown page under [directory] (vault
 * relative, empty for the vault root) and returns its vault-relative path. The
 * file name is timestamped so creating a note is truly one tap; the display
 * title comes from frontmatter/H1 and can be renamed later without blocking the
 * first keystroke.
 */
fun createNote(
    engine: Engine,
    now: LocalDateTime = LocalDateTime.now(),
    directory: String = "",
): String {
    val stem = now.format(DateTimeFormatter.ofPattern("yyyy-MM-dd-HHmm", Locale.US))
    // i18n: default note body written to disk, not UI copy
    val content = "---\ntitle: Untitled\ncreated: ${now.toLocalDate()}\n---\n\n# Untitled\n\n"
    val prefix = directory.trim('/').let { if (it.isEmpty()) "" else "$it/" }
    var path = "$prefix$stem.md"
    var suffix = 2
    while (!engine.createNoteIfAbsent(path, content)) {
        path = "$prefix$stem-$suffix.md"
        suffix++
    }
    return path
}

/**
 * Canonical key for comparing a raw `[[target]]` with an indexed ref target.
 * Strips alias/heading/block suffixes, the Markdown extension and case, so
 * `[[Note#H]]`, `[[Note|alias]]` and `Note.md` all compare equal.
 */
internal fun wikiTargetKey(raw: String): String =
    raw.trim()
        .substringBefore('|')
        .substringBefore('#')
        .substringBefore('^')
        .trim()
        .removePrefix("./")
        .removeSuffix(".md")
        .lowercase()

/**
 * Resolves an Obsidian wiki target (`[[Name]]`, `[[folder/Name]]`,
 * `[[Name#heading]]`, `[[Name|alias]]`) to a vault-relative note path. Exact
 * paths win, then the same folder, then the file name, then the H1/frontmatter
 * title, then aliases. [pageSize] is injectable only so tests can exercise
 * paging without creating a 500-note vault.
 */
fun resolveNoteLink(
    engine: Engine,
    rawTarget: String,
    fromPath: String = "",
    pageSize: Int = 500,
): String? {
    val target = rawTarget.trim()
        .substringBefore('|')
        .substringBefore('#')
        .substringBefore('^')
        .trim()
    if (target.isEmpty()) return null

    val notes = allNotes(engine, pageSize)
    fun exact(candidate: String): String? =
        notes.firstOrNull { it.path.equals(candidate, ignoreCase = true) }?.path

    val withExtension = if (target.endsWith(".md", ignoreCase = true)) target else "$target.md"
    exact(target)?.let { return it }
    exact(withExtension)?.let { return it }

    val fromDir = fromPath.substringBeforeLast('/', "")
    if (fromDir.isNotEmpty()) {
        exact("$fromDir/$withExtension")?.let { return it }
    }

    val stem = target.substringAfterLast('/').removeSuffix(".md")
    fun stemMatches(note: NoteSummary): Boolean =
        note.path.substringAfterLast('/').removeSuffix(".md").equals(stem, ignoreCase = true)

    // Ties between same-named notes go to the shallowest path, like Obsidian's
    // shortest-path rule, so a bare link resolves stably instead of by index order.
    notes.filter(::stemMatches)
        .minWithOrNull(
            compareBy<NoteSummary> { it.path.count { character -> character == '/' } }
                .thenBy { it.path.length }
                .thenBy { it.path },
        )
        ?.let { return it.path }

    notes.firstOrNull { note ->
        listOfNotNull(note.title, note.frontmatterTitle).any {
            it.equals(target, ignoreCase = true) || it.equals(stem, ignoreCase = true)
        }
    }?.let { return it.path }

    notes.firstOrNull { note ->
        note.aliases.any {
            it.equals(target, ignoreCase = true) || it.equals(stem, ignoreCase = true)
        }
    }?.let { return it.path }
    return null
}

/** One engine query is capped at 500 rows; page so large vaults resolve fully. */
private fun allNotes(engine: Engine, pageSize: Int): List<NoteSummary> {
    val effective = pageSize.coerceIn(1, 500)
    val notes = ArrayList<NoteSummary>()
    var offset = 0
    while (true) {
        val page = engine.queryNotes(
            NoteQuery(limit = effective, offset = offset, sort = NoteSort.PATH),
        )
        if (page.isEmpty()) break
        notes += page
        if (page.size < effective) break
        offset += page.size
    }
    return notes
}

/**
 * Renames a note from its display title: updates frontmatter `title` and the
 * first H1 in place, rewrites wiki links across the vault, then moves the file.
 * Returns the new vault-relative path.
 */
fun renameNote(engine: Engine, oldPath: String, newTitle: String): String {
    val title = newTitle.trim().ifEmpty {
        oldPath.substringAfterLast('/').removeSuffix(".md")
    }
    val oldText = engine.vault.read(oldPath)
    val oldTitle = noteTitleFromText(oldText, oldPath)
    val dir = oldPath.substringBeforeLast('/', "")
    val base = sanitizeNoteName(title)
    var newPath = if (dir.isEmpty()) "$base.md" else "$dir/$base.md"
    // A case-only rename is the same file on a case-insensitive store: exists()
    // would report the target present, so don't add a -2 suffix.
    val caseOnly = newPath != oldPath &&
        newPath.equals(oldPath, ignoreCase = true) &&
        engine.vault.listMarkdownFiles().none { it == newPath }
    if (!caseOnly) {
        var suffix = 2
        while (newPath != oldPath && engine.vault.exists(newPath)) {
            val suffixed = "$base-$suffix"
            newPath = if (dir.isEmpty()) "$suffixed.md" else "$dir/$suffixed.md"
            suffix++
        }
    }

    // Move first: if the rename itself fails, other notes must not already
    // point at a path that was never created. Engine.moveNote rewrites
    // path-based targets; the pass below still handles title-based links.
    if (newPath != oldPath) {
        if (caseOnly) {
            // Move old -> temporary -> new. Writing the new name directly and
            // then removing the old one would remove the same file on a
            // case-insensitive store.
            var tempPath = if (dir.isEmpty()) "$base.__rename_tmp__.md" else "$dir/$base.__rename_tmp__.md"
            var tempSuffix = 2
            while (engine.vault.exists(tempPath)) {
                tempPath = if (dir.isEmpty()) "$base.__rename_tmp__-$tempSuffix.md" else "$dir/$base.__rename_tmp__-$tempSuffix.md"
                tempSuffix++
            }
            engine.moveNote(oldPath, tempPath)
            try {
                engine.moveNote(tempPath, newPath)
            } catch (e: Throwable) {
                runCatching { engine.moveNote(tempPath, oldPath) }
                throw e
            }
        } else {
            engine.moveNote(oldPath, newPath)
        }
    }

    val newStem = newPath.substringAfterLast('/').removeSuffix(".md")
    for (path in engine.vault.listMarkdownFiles()) {
        val original = runCatching { engine.vault.read(path) }.getOrNull() ?: continue
        val withTitle = if (path == newPath) retitle(original, title) else original
        val rewritten = rewriteWikiLinks(
            text = withTitle,
            oldPath = oldPath,
            oldTitle = oldTitle,
            newPath = newPath,
            newStem = newStem,
        )
        if (rewritten != original) {
            runCatching { engine.updateNote(path, rewritten) }
        }
    }
    return newPath
}

/** Display title rule used by the reader: frontmatter title, then first H1, then file stem. */
internal fun noteTitleFromText(text: String, path: String): String {
    val split = Frontmatter.split(text)
    return split.first.scalarValue("title")
        ?: Regex("(?m)^#\\s+(.+)$").find(split.second)?.groupValues?.get(1)?.trim()
        ?: path.substringAfterLast('/').removeSuffix(".md")
}

private fun retitle(text: String, title: String): String {
    val split = Frontmatter.split(text)
    val front = if (split.first.lines.any { it.trim().startsWith("title:") }) {
        split.first.withField("title", title)
    } else {
        split.first
    }
    // Lambda replacement: a literal title containing $ or \ must not be
    // interpreted as a regex group reference.
    val body = split.second.replaceFirst(
        Regex("(?m)^#\\s+.*$"),
        Regex.escapeReplacement("# $title"),
    )
    return front.blockText + body
}

private fun sanitizeNoteName(title: String): String {
    val cleaned = title
        .replace(Regex("""[\\/:*?"<>|\u0000-\u001f]"""), "-")
        .replace(Regex("\\s+"), " ")
        .trim()
        .trimEnd('.')
        .take(80)
        .trim()
    // i18n: default note title written to disk, not UI copy
    return cleaned.ifEmpty { "Untitled" }
}

private val WIKI_LINK = Regex("""(!?)\[\[([^\]]+)]]""")

/** Common non-note embed targets; a same-named note must not rewrite these. */
private val ATTACHMENT_EXTENSIONS = setOf(
    "png", "jpg", "jpeg", "gif", "webp", "svg", "bmp", "pdf",
    "txt", "csv", "json", "zip", "mp3", "wav", "m4a", "mp4", "mov", "canvas",
)

private fun rewriteWikiLinks(
    text: String,
    oldPath: String,
    oldTitle: String,
    newPath: String,
    newStem: String,
): String = WIKI_LINK.replace(text) { match ->
    val destination = match.groupValues[2]
    val aliasParts = destination.split("|", limit = 2)
    val reference = aliasParts[0]
    val alias = if (aliasParts.size == 2) "|${aliasParts[1]}" else ""
    val referenceParts = reference.split("#", limit = 2)
    val target = referenceParts[0].trim()
    val heading = if (referenceParts.size == 2) "#${referenceParts[1]}" else ""
    if (target.isEmpty()) return@replace match.value

    val targetStem = target.substringAfterLast('/').removeSuffix(".md")
    val oldStem = oldPath.substringAfterLast('/').removeSuffix(".md")
    if (target.substringAfterLast('.', "").lowercase() in ATTACHMENT_EXTENSIONS) {
        return@replace match.value
    }
    // An explicit path must match the whole old path. Matching only the file
    // name would rewrite [[A/Project]] when B/Project is renamed.
    val matches = target.equals(oldPath, ignoreCase = true) ||
        target.equals(oldPath.removeSuffix(".md"), ignoreCase = true) ||
        (!target.contains('/') && (
            targetStem.equals(oldStem, ignoreCase = true) ||
                targetStem.equals(oldTitle, ignoreCase = true)
            ))
    if (!matches) return@replace match.value

    val replacement = if (target.contains('/') || target.endsWith(".md", ignoreCase = true)) {
        newPath.removeSuffix(".md") + if (target.endsWith(".md", ignoreCase = true)) ".md" else ""
    } else {
        newStem
    }
    match.groupValues[1] + "[[" + replacement + heading + alias + "]]"
}

/**
 * Vault path a missing wiki link would create. Bare targets go next to the
 * linking note; explicit folders stay vault-relative. Returns null for targets
 * that are unsafe or point at a non-Markdown file.
 */
fun linkedNotePath(rawTarget: String, fromPath: String = ""): String? {
    val target = rawTarget.trim()
        .substringBefore('|')
        .substringBefore('#')
        .substringBefore('^')
        .trim()
        .removePrefix("./")
    if (target.isEmpty()) return null
    if (target.startsWith("/") || target.contains('\\') || target.contains(':')) return null
    if (target.split('/').any { it.isEmpty() || it == ".." || it == "." }) return null
    val withExtension = when {
        target.endsWith(".md", ignoreCase = true) -> target
        target.substringAfterLast('/').contains('.') -> return null
        else -> "$target.md"
    }
    if (withExtension.contains('/')) return withExtension
    val directory = fromPath.substringBeforeLast('/', "")
    return if (directory.isEmpty()) withExtension else "$directory/$withExtension"
}

/**
 * Creates the note a missing wiki link points at, unless it already exists.
 * Returns the vault-relative path to open, or null when the target is unusable.
 */
fun createLinkedNote(engine: Engine, rawTarget: String, fromPath: String = ""): String? {
    val path = linkedNotePath(rawTarget, fromPath) ?: return null
    val title = path.substringAfterLast('/').removeSuffix(".md")
    engine.createNoteIfAbsent(path, "# $title\n")
    return path
}

/**
 * Deletes [path] from the index/vault. When [deleteAttachments] is true, files
 * imported from this note (Engine asset records linkedFrom == path) are removed
 * too, unless another note still links to or embeds them. The default keeps
 * every attachment.
 */
fun deleteNote(engine: Engine, path: String, deleteAttachments: Boolean = false) {
    // Read before purge: removing the note's index row also drops its linkedFrom
    // asset rows.
    val attachments = if (deleteAttachments) engine.assets(linkedFrom = path) else emptyList()
    engine.purgeNote(path)
    attachments.forEach { asset ->
        if (!engine.assetReferencedElsewhere(asset.path, excluding = path)) {
            engine.removeAsset(asset.path)
        }
    }
}

/** Resolves an Obsidian image/file embed target relative to the note that contains it. */
fun resolveAttachmentPath(engine: Engine, rawTarget: String, fromPath: String = ""): String? {
    val target = rawTarget.trim()
        .substringBefore('|')
        .substringBefore('#')
        .trim()
        .removePrefix("![[")
        .removeSuffix("]]")
        .removePrefix("[[")
        .removeSuffix("]]")
    if (target.isEmpty()) return null
    val clean = target.removePrefix("./").trimStart('/')
    val directory = fromPath.substringBeforeLast('/', "")
    val candidates = buildList {
        add(clean)
        add("attachments/$clean")
        if (directory.isNotEmpty()) add("$directory/$clean")
        if (directory.isNotEmpty()) add("$directory/attachments/$clean")
        add("attachments/${clean.substringAfterLast('/')}")
    }.distinct()
    return candidates.firstOrNull { engine.vault.exists(it) }
}

/** Opens or creates the Markdown note for [day], named `yyyy-MM-dd.md`. */
fun openOrCreateDailyNote(
    engine: Engine,
    day: java.time.LocalDate = java.time.LocalDate.now(),
): String {
    val path = "$day.md"
    val content = "---\ntitle: $day\ncreated: $day\n---\n\n# $day\n\n"
    engine.createNoteIfAbsent(path, content)
    return path
}
