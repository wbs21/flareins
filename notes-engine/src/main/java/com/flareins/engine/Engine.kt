package com.flareins.engine

import java.io.Closeable
import java.io.File
import java.io.InputStream
import java.security.DigestInputStream
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlin.random.Random

/**
 * FlareIns Engine — headless note engine, no Android UI dependency.
 *
 * `.md` files are the source of truth; SQLite is a derived, rebuildable index.
 * Mutating calls serialize file + index updates under one lock; each call is a
 * short critical section so the App can keep the keyboard-first P0 path.
 */
class Engine(
    vaultRoot: File,
    indexFile: File,
    scopes: List<Scope> = listOf(Scope.FULL),
    config: VaultConfig = VaultConfig.DEFAULT,
    deviceName: String? = null,
    backend: VaultBackend? = null,
    recoveryRoot: File? = null,
) : Closeable {
    val vault = if (backend == null) Vault(vaultRoot, config) else Vault(vaultRoot, config, backend)
    private val index: IndexDatabase
    private val lock = ReentrantLock()
    private val changeListeners = java.util.concurrent.CopyOnWriteArrayList<() -> Unit>()

    private val registeredScopes: List<Scope>
    private val recoveryBase = recoveryRoot ?: vaultRoot
    val recoveryRoot: File get() = recoveryBase
    val recoveryDirectory: File get() = recovery.directory
    private val recovery = RecoveryStore(recoveryBase, deviceName = deviceName)
    private val relations by lazy { EngineRelations(this) }
    private val queries by lazy { EngineQueries(this) }
    private val vaultRestore by lazy { EngineVaultRestore(this) }
    internal val indexStore: IndexDatabase get() = index
    internal val recoveryStore: RecoveryStore get() = recovery

    init {
        indexFile.parentFile?.mkdirs()
        index = IndexDatabase.open(indexFile.absolutePath)
        registeredScopes = scopes.ifEmpty { listOf(Scope.FULL) }
        if (!index.isSchemaCompatible) {
            rebuild(Scope.FULL)
            index.stampSchemaVersion()
        }
        recovery.purgeExpired()
        recovery.backfillPaths(vault.listMarkdownFiles())
    }

    // MARK: - Lifecycle / consistency

    override fun close() = lock.withLock { index.close() }

    /** Incrementally brings the index in sync with files whose signature changed. */
    fun reconcile(scope: Scope = Scope.FULL) = lock.withLock {
        if (reconcileUnlocked(scope)) noteChanged()
    }

    /** Rebuilds the whole index from vault files (recovery after corruption/config change). */
    fun rebuild(scope: Scope = Scope.FULL) = lock.withLock {
        index.clearAll()
        reconcileUnlocked(scope)
        noteChanged()
    }

    private fun reconcileUnlocked(scope: Scope): Boolean {
        val files = vault.listMarkdownFiles()
        val indexed = index.allSignatures()
        val seen = mutableSetOf<String>()
        var changed = false

        for (path in files) {
            if (!scope.canRead(path)) continue
            seen.add(path)
            val signature = vault.signature(path) ?: continue
            if (indexed[path] == signature) continue
            val parsed = MarkdownParser.parse(vault.read(path), path)
            index.replaceNote(path, signature, parsed)
            changed = true
        }
        for (path in indexed.keys) {
            if (path in seen) continue
            // Keep notes that still exist but are outside this caller's scope.
            if (vault.exists(path) && !scope.canRead(path)) continue
            index.removeNote(path)
            changed = true
        }
        return changed
    }

    // MARK: - Write API

    /** Creates or replaces a page and writes through to the index in one critical section. */
    fun createNote(path: String, content: String, scope: Scope = Scope.FULL) {
        authorizeWrite(path, scope)
        lock.withLock { writePageUnlocked(path, content) }
    }

    /**
     * Creates [path] only when no file exists yet. Returns false and writes
     * nothing otherwise, so a concurrent sync or screen cannot be overwritten
     * between an existence check and a create.
     */
    fun createNoteIfAbsent(path: String, content: String, scope: Scope = Scope.FULL): Boolean =
        lock.withLock {
            authorizeWrite(path, scope)
            val normalized = vault.normalize(path)
            if (vault.exists(normalized)) return@withLock false
            writePageUnlocked(normalized, content)
            true
        }

    fun updateNote(path: String, content: String, scope: Scope = Scope.FULL) {
        authorizeWrite(path, scope)
        if (!vault.exists(path)) throw EngineError(EngineError.Code.NOTE_NOT_FOUND, path)
        lock.withLock { writePageUnlocked(path, content) }
    }

    /** Soft delete: records `deleted` and `deletedAt`, preserving all other fields. */
    fun deleteNote(path: String, scope: Scope = Scope.FULL) {
        authorizeWrite(path, scope)
        if (!vault.exists(path)) throw EngineError(EngineError.Code.NOTE_NOT_FOUND, path)
        lock.withLock {
            val split = Frontmatter.split(vault.read(path))
            val updated = split.first
                .withField("deleted", "true")
                .withField("deletedAt", localTimestamp())
                .blockText + split.second
            writePageUnlocked(path, updated)
        }
    }

    /** Hard delete: removes the file and all of its derived rows. */
    fun purgeNote(path: String, scope: Scope = Scope.FULL) {
        authorizeWrite(path, scope)
        if (!vault.exists(path)) throw EngineError(EngineError.Code.NOTE_NOT_FOUND, path)
        lock.withLock {
            recovery.snapshot(path, vault.read(path))
            vault.remove(path)
            index.removeNote(path)
            noteChanged()
        }
    }

    /** Renames a note and rewrites wiki links that target it throughout the vault. */
    fun moveNote(from: String, to: String, scope: Scope = Scope.FULL) {
        authorizeWrite(from, scope)
        authorizeWrite(to, scope)
        if (!vault.exists(from)) throw EngineError(EngineError.Code.NOTE_NOT_FOUND, from)
        if (from == to) return
        if (vault.exists(to)) throw EngineError(EngineError.Code.NOTE_EXISTS, to)
        lock.withLock {
            val sourceText = vault.read(from)
            // Stage all rewrites before touching disk so a parsing failure cannot
            // leave the vault half-renamed.
            val rewrites = mutableListOf<Pair<String, String>>()
            for (path in vault.listMarkdownFiles()) {
                if (path == from || !scope.canWrite(path)) continue
                val original = vault.read(path)
                val rewritten = rewriteWikiTargets(original, from, to)
                if (rewritten != original) rewrites.add(path to rewritten)
            }
            rewrites.forEach { (path, text) -> writePageUnlocked(path, text) }
            val movedText = rewriteWikiTargets(sourceText, from, to)
            recovery.snapshot(from, sourceText)
            writePageUnlocked(to, movedText)
            vault.remove(from)
            recovery.movePath(from, to)
            index.reassignAssets(from, to)
            index.removeNote(from)
        }
    }

    /** Restores a soft-deleted note by removing its `deleted` frontmatter field. */
    fun restoreNote(path: String, scope: Scope = Scope.FULL) {
        authorizeWrite(path, scope)
        if (!vault.exists(path)) throw EngineError(EngineError.Code.NOTE_NOT_FOUND, path)
        lock.withLock {
            val split = Frontmatter.split(vault.read(path))
            val updated = split.first
                .withField("deleted", null)
                .withField("deletedAt", null)
                .blockText + split.second
            writePageUnlocked(path, updated)
        }
    }

    /** Permanently removes deleted pages and archived blocks older than the retention window. */
    fun purgeExpiredTrash(
        retentionDays: Long = 30,
        now: Date = Date(),
        scope: Scope = Scope.FULL,
    ): Int = lock.withLock {
        val cutoff = now.time - retentionDays.coerceAtLeast(0) * 24 * 60 * 60 * 1000
        var removed = 0
        for (path in vault.listMarkdownFiles()) {
            if (!scope.canRead(path) || !scope.canWrite(path)) continue
            val text = vault.read(path)
            val split = Frontmatter.split(text)
            if (split.first.deleted) {
                val deletedAt = split.first.deletedAt?.let(::parseTimestamp)
                    ?: vault.signature(path)?.mtimeMs
                    ?: now.time
                if (deletedAt <= cutoff) {
                    vault.remove(path)
                    index.removeNote(path)
                    removed++
                }
            } else if (path.startsWith("${vault.config.archiveDirectory}/")) {
                val purged = purgeExpiredArchiveEntries(split.second, cutoff)
                if (purged.first > 0) {
                    writePageUnlocked(path, split.first.blockText + purged.second)
                    removed += purged.first
                }
            }
        }
        if (removed > 0) noteChanged()
        removed
    }

    /**
     * Appends one explicit outline block to a page (daily journal by default).
     *
     * Explicit blocks are the addressable kind: tasks, structured inserts and
     * paragraphs that need references/archive. They keep an Obsidian `^blockid`
     * but no per-block creation timestamp; the page date plus append order is
     * enough for the timeline.
     */
    fun appendBlock(
        text: String,
        page: String? = null,
        scope: Scope = Scope.FULL,
    ): BlockSummary {
        val target = page ?: vault.journalPath()
        authorizeWrite(target, scope)
        val trimmed = stripStructuralPrefix(normalizeBlockText(text), TaskState.NONE)
        if (trimmed.isEmpty()) throw EngineError(EngineError.Code.INVALID_QUERY, "empty block")

        return lock.withLock {
            val existing = if (vault.exists(target)) vault.read(target) else ""
            val split = Frontmatter.split(existing)
            val frontmatter = if (split.first.lines.isEmpty())
                Frontmatter(listOf("tags: [journal]", "created: ${localDate()}"))
            else split.first
            var body = split.second
            if (body.isNotEmpty() && !body.endsWith("\n")) body += "\n"

            val blockID = newBlockID()
            body += "- $trimmed ^$blockID\n"
            writePageUnlocked(target, frontmatter.blockText + body)

            index.blockSummary(target, blockID)
                ?: throw EngineError(EngineError.Code.INDEX_FAILED, "block not indexed after write")
        }
    }

    /**
     * Appends ordinary prose as a plain Markdown paragraph.
     *
     * No `created::` and no `^blockid` are written: prose stays implicit, is
     * indexed with a synthetic in-memory ID, and is only promoted to an explicit
     * block when it is referenced, archived or moved.
     */
    fun appendParagraph(
        text: String,
        page: String? = null,
        scope: Scope = Scope.FULL,
    ): BlockSummary {
        val target = page ?: vault.journalPath()
        authorizeWrite(target, scope)
        val trimmed = stripStructuralPrefix(normalizeBlockText(text), TaskState.NONE)
        if (trimmed.isEmpty()) throw EngineError(EngineError.Code.INVALID_QUERY, "empty block")

        return lock.withLock {
            val existing = if (vault.exists(target)) vault.read(target) else ""
            val split = Frontmatter.split(existing)
            val frontmatter = if (split.first.lines.isEmpty())
                Frontmatter(listOf("tags: [journal]", "created: ${localDate()}"))
            else split.first
            var body = split.second
            if (body.isNotEmpty() && !body.endsWith("\n")) body += "\n"
            if (body.isNotEmpty() && !body.endsWith("\n\n")) body += "\n"
            body += "$trimmed\n"
            val content = frontmatter.blockText + body
            val expectedLine = content.split("\n").indexOfLast { it.isNotBlank() } + 1
            writePageUnlocked(target, content)

            index.blockSummaryAtLine(target, expectedLine)
                ?: throw EngineError(EngineError.Code.INDEX_FAILED, "paragraph not indexed after write")
        }
    }

    /**
     * Inserts a plain prose paragraph directly after an existing block, so a new
     * thought can be added where the user is reading instead of at the page end.
     */
    fun insertParagraphAfter(
        blockID: String,
        text: String,
        page: String,
        scope: Scope = Scope.FULL,
    ): BlockSummary {
        authorizeWrite(page, scope)
        val trimmed = stripStructuralPrefix(normalizeBlockText(text), TaskState.NONE)
        if (trimmed.isEmpty()) throw EngineError(EngineError.Code.INVALID_QUERY, "empty block")

        return lock.withLock {
            val content = vault.read(page)
            val block = MarkdownParser.parse(content, page).blocks
                .firstOrNull { it.blockID == blockID && it.line > 0 }
                ?: throw EngineError(EngineError.Code.BLOCK_NOT_FOUND, "$page#^$blockID")
            val lines = content.split("\n").toMutableList()
            val targetIndex = block.line - 1
            val original = lines.getOrElse(targetIndex) { "" }
            val indent = original.takeWhile { it == ' ' || it == '\t' }
            var lastLine = targetIndex
            if (block.isCode) {
                val marker = original.trimStart().takeWhile { it == '`' || it == '~' }.ifEmpty { "```" }
                lastLine = (block.line until lines.size).firstOrNull { index ->
                    val value = lines[index].trim()
                    value.length >= marker.length && value.all { it == marker.first() }
                } ?: lines.lastIndex
            } else {
                // Insert after the subtree so children stay attached to their parent.
                for (index in block.line until lines.size) {
                    val childIndent = lines[index].takeWhile { it == ' ' || it == '\t' }.length
                    if (childIndent <= indent.length) break
                    lastLine = index
                }
            }
            val insertAt = lastLine + 1
            lines.add(insertAt, "$indent$trimmed")
            writePageUnlocked(page, lines.joinToString("\n"))

            val expectedLine = insertAt + 1
            index.blockSummaryAtLine(page, expectedLine)
                ?: throw EngineError(EngineError.Code.INDEX_FAILED, "inserted paragraph not indexed")
        }
    }

    /** Replaces one block's text in place, keeping existing Obsidian metadata such as `^blockid`. */
    fun updateBlock(
        blockID: String,
        page: String,
        text: String,
        scope: Scope = Scope.FULL,
    ): BlockSummary {
        authorizeWrite(page, scope)

        return lock.withLock {
            val content = vault.read(page)
            val parsed = MarkdownParser.parse(content, page)
            val block = parsed.blocks.firstOrNull { it.blockID == blockID && it.line > 0 }
                ?: throw EngineError(EngineError.Code.BLOCK_NOT_FOUND, "$page#^$blockID")
            val lines = content.split("\n").toMutableList()
            if (block.line > lines.size) throw EngineError(EngineError.Code.BLOCK_NOT_FOUND, "line out of range")

            if (block.isCode) {
                val openIndex = block.line - 1
                val opening = lines[openIndex]
                val marker = opening.trimStart()
                    .takeWhile { it == '`' || it == '~' }
                    .ifEmpty { "```" }
                val closingIndex = (openIndex + 1 until lines.size).firstOrNull {
                    lines[it].trim().startsWith(marker)
                } ?: lines.lastIndex
                val fenceIndent = opening.takeWhile { it == ' ' || it == '\t' }
                val code = normalizeCodeText(text)
                val replacement = buildList {
                    add(opening)
                    if (code.isNotEmpty()) addAll(code.split("\n"))
                    add(fenceIndent + marker)
                }
                repeat(closingIndex - openIndex + 1) { lines.removeAt(openIndex) }
                lines.addAll(openIndex, replacement)
                writePageUnlocked(page, lines.joinToString("\n"))

                return@withLock index.blockSummary(page, blockID)
                    ?: throw EngineError(EngineError.Code.INDEX_FAILED, "updated code block not indexed")
            }

            val trimmed = normalizeBlockText(text)
            if (trimmed.isEmpty()) throw EngineError(EngineError.Code.INVALID_QUERY, "empty block")
            val original = lines[block.line - 1]
            val indent = original.takeWhile { it == ' ' || it == '\t' }
            val metadata = metadataFor(block)
            val bodyForState = if (block.isOutline) block.taskState else TaskState.NONE
            val body = stripStructuralPrefix(trimmed, bodyForState)
            if (body.isEmpty()) throw EngineError(EngineError.Code.INVALID_QUERY, "empty block")
            lines[block.line - 1] = if (block.isOutline) {
                "$indent- ${taskMarker(block.taskState)}$body$metadata"
            } else {
                val heading = HEADING_PREFIX_REGEX.find(original)?.value.orEmpty()
                "$indent$heading$body$metadata"
            }
            writePageUnlocked(page, lines.joinToString("\n"))

            index.blockSummary(page, blockID)
                ?: throw EngineError(EngineError.Code.INDEX_FAILED, "updated block not indexed")
        }
    }

    /**
     * Removes an implicit paragraph from the page without archiving it.
     *
     * Prose deletion is a light operation: the pre-delete snapshot created by
     * [writePageUnlocked] keeps it recoverable through page history.
     */
    fun deleteParagraph(
        blockID: String,
        page: String,
        scope: Scope = Scope.FULL,
    ) {
        authorizeWrite(page, scope)
        lock.withLock {
            val content = vault.read(page)
            val block = MarkdownParser.parse(content, page).blocks
                .firstOrNull { it.blockID == blockID && it.line > 0 }
                ?: throw EngineError(EngineError.Code.BLOCK_NOT_FOUND, "$page#^$blockID")
            val lines = content.split("\n").toMutableList()
            val lineIndex = block.line - 1
            if (lineIndex !in lines.indices) {
                throw EngineError(EngineError.Code.BLOCK_NOT_FOUND, "line out of range")
            }
            if (block.isCode) {
                val opening = lines[lineIndex]
                val marker = opening.trimStart()
                    .takeWhile { it == '`' || it == '~' }
                    .ifEmpty { "```" }
                val closingIndex = (lineIndex + 1 until lines.size).firstOrNull {
                    lines[it].trim().startsWith(marker)
                } ?: lines.lastIndex
                repeat(closingIndex - lineIndex + 1) { lines.removeAt(lineIndex) }
                writePageUnlocked(page, lines.joinToString("\n"))
                return@withLock
            }
            if (block.hasExplicitID || block.taskState != TaskState.NONE) {
                throw EngineError(EngineError.Code.INVALID_QUERY, "explicit blocks must be archived")
            }
            lines.removeAt(lineIndex)
            writePageUnlocked(page, lines.joinToString("\n"))
        }
    }

    /** Changes a block's outline level by ±1 (Tab / Shift-Tab). Descendants follow. */
    fun indentBlock(
        blockID: String,
        page: String,
        delta: Int,
        scope: Scope = Scope.FULL,
    ): BlockSummary {
        authorizeWrite(page, scope)
        if (delta != -1 && delta != 1) {
            throw EngineError(EngineError.Code.INVALID_QUERY, "delta must be ±1")
        }
        return lock.withLock {
            val content = vault.read(page)
            val parsed = MarkdownParser.parse(content, page)
            val block = parsed.blocks.firstOrNull { it.blockID == blockID }
                ?: throw EngineError(EngineError.Code.BLOCK_NOT_FOUND, "$page#^$blockID")
            if (!block.isOutline) {
                throw EngineError(EngineError.Code.INVALID_QUERY, "only outline blocks can be indented")
            }
            val touched = parsed.blocks.filter {
                it.line == block.line || (it.line > block.line && it.indent > block.indent)
            }
            val lines = content.split("\n").toMutableList()
            for (item in touched) {
                val lineIndex = item.line - 1
                if (lineIndex !in lines.indices) continue
                val original = lines[lineIndex]
                val body = original.dropWhile { it == ' ' || it == '\t' }
                val currentWidth = original.length - body.length
                val newWidth = maxOf(0, currentWidth + delta * 2)
                lines[lineIndex] = " ".repeat(newWidth) + body
            }
            writePageUnlocked(page, lines.joinToString("\n"))

            index.blockSummary(page, blockID)
                ?: throw EngineError(EngineError.Code.INDEX_FAILED, "indented block not indexed")
        }
    }

    /** Cycles a task marker TODO -> DOING -> DONE -> TODO, Logseq style. */
    fun toggleTask(
        blockID: String,
        page: String,
        scope: Scope = Scope.FULL,
    ): BlockSummary {
        authorizeWrite(page, scope)
        return lock.withLock {
            val content = vault.read(page)
            val parsed = MarkdownParser.parse(content, page)
            val block = parsed.blocks.firstOrNull { it.blockID == blockID && it.line > 0 }
                ?: throw EngineError(EngineError.Code.BLOCK_NOT_FOUND, "$page#^$blockID")
            if (!block.isOutline) {
                throw EngineError(EngineError.Code.INVALID_QUERY, "only outline blocks can become tasks")
            }
            val lines = content.split("\n").toMutableList()
            val lineIndex = block.line - 1
            if (lineIndex !in lines.indices) throw EngineError(EngineError.Code.BLOCK_NOT_FOUND, "line out of range")

            val original = lines[lineIndex]
            val indent = original.takeWhile { it == ' ' || it == '\t' }
            var body = original.drop(indent.length)
            if (body.startsWith("- ")) body = body.drop(2)
            body = TASK_MARKER_REGEX.replace(body, "")

            val newMarker = when (block.taskState) {
                TaskState.TODO -> "- DOING "
                TaskState.DOING -> "- [x] "
                TaskState.DONE, TaskState.NONE, TaskState.WAITING, TaskState.CANCELED -> "- [ ] "
            }
            if (body.startsWith("[ ] ") || body.startsWith("[x] ") || body.startsWith("[X] ")) {
                body = body.drop(4)
            }
            lines[lineIndex] = indent + newMarker + body
            if (block.taskState == TaskState.DOING && block.repeat != TaskRepeat.NONE) {
                insertNextOccurrence(parsed, block, lines, body, indent)
            }
            writePageUnlocked(page, lines.joinToString("\n"))

            index.blockSummary(page, blockID)
                ?: throw EngineError(EngineError.Code.INDEX_FAILED, "task block not indexed")
        }
    }

    /** Marks a task complete directly; used by notification actions. */
    fun completeTask(
        blockID: String,
        page: String,
        scope: Scope = Scope.FULL,
    ): BlockSummary {
        authorizeWrite(page, scope)
        return lock.withLock {
            val content = vault.read(page)
            val parsed = MarkdownParser.parse(content, page)
            val block = parsed.blocks.firstOrNull { it.blockID == blockID && it.line > 0 }
                ?: throw EngineError(EngineError.Code.BLOCK_NOT_FOUND, "$page#^$blockID")
            if (!block.isOutline) {
                throw EngineError(EngineError.Code.INVALID_QUERY, "only outline blocks can become tasks")
            }
            val lines = content.split("\n").toMutableList()
            val lineIndex = block.line - 1
            if (lineIndex !in lines.indices) throw EngineError(EngineError.Code.BLOCK_NOT_FOUND, "line out of range")
            val original = lines[lineIndex]
            val indent = original.takeWhile { it == ' ' || it == '\t' }
            var body = original.drop(indent.length)
            if (body.startsWith("- ")) body = body.drop(2)
            body = TASK_MARKER_REGEX.replace(body, "")
            if (body.startsWith("[ ] ") || body.startsWith("[x] ") || body.startsWith("[X] ")) {
                body = body.drop(4)
            }
            if (block.taskState != TaskState.DONE) {
                lines[lineIndex] = "$indent- [x] $body"
                if (block.repeat != TaskRepeat.NONE) {
                    insertNextOccurrence(parsed, block, lines, body, indent)
                }
                writePageUnlocked(page, lines.joinToString("\n"))
            }

            index.blockSummary(page, blockID)
                ?: throw EngineError(EngineError.Code.INDEX_FAILED, "completed task not indexed")
        }
    }

    /** Sets or clears a task's scheduled date (`scheduled:: YYYY-MM-DD`). */
    fun scheduleBlock(
        blockID: String,
        page: String,
        date: String?,
        scope: Scope = Scope.FULL,
    ): BlockSummary {
        authorizeWrite(page, scope)
        if (date != null && !SCHEDULED_DATE_PATTERN.matches(date)) {
            throw EngineError(EngineError.Code.INVALID_QUERY, "invalid scheduled date")
        }
        return lock.withLock {
            val content = vault.read(page)
            val block = MarkdownParser.parse(content, page).blocks
                .firstOrNull { it.blockID == blockID && it.line > 0 }
                ?: throw EngineError(EngineError.Code.BLOCK_NOT_FOUND, "$page#$blockID")
            val lines = content.split("\n").toMutableList()
            val original = lines[block.line - 1]
            val suffix = METADATA_SUFFIX_REGEX.find(original)?.value.orEmpty()
            var base = original.removeSuffix(suffix).trimEnd()
            base = SCHEDULED_REGEX.replace(base, "").trimEnd()
            if (date != null) base += " scheduled:: $date"
            lines[block.line - 1] = if (suffix.isEmpty()) base else "$base $suffix".trimEnd()
            writePageUnlocked(page, lines.joinToString("\n"))

            index.blockSummary(page, blockID)
                ?: throw EngineError(EngineError.Code.INDEX_FAILED, "scheduled block not indexed")
        }
    }

    /** Sets or clears `priority:: low|medium|high` on a task. */
    fun setTaskPriority(
        blockID: String,
        page: String,
        priority: TaskPriority,
        scope: Scope = Scope.FULL,
    ): BlockSummary {
        authorizeWrite(page, scope)
        return lock.withLock {
            val content = vault.read(page)
            val block = MarkdownParser.parse(content, page).blocks
                .firstOrNull { it.blockID == blockID && it.line > 0 }
                ?: throw EngineError(EngineError.Code.BLOCK_NOT_FOUND, "$page#$blockID")
            val lines = content.split("\n").toMutableList()
            val original = lines[block.line - 1]
            val suffix = METADATA_SUFFIX_REGEX.find(original)?.value.orEmpty()
            var base = original.removeSuffix(suffix).trimEnd()
            base = replaceMetadataToken(base, PRIORITY_REGEX, "")
            if (priority != TaskPriority.NONE) base += " priority:: ${priority.marker}"
            lines[block.line - 1] = if (suffix.isEmpty()) base else "$base $suffix".trimEnd()
            writePageUnlocked(page, lines.joinToString("\n"))

            index.blockSummary(page, blockID)
                ?: throw EngineError(EngineError.Code.INDEX_FAILED, "priority update not indexed")
        }
    }

    /** Sets or clears `repeat:: daily|weekly|monthly` on a task. */
    fun setTaskRepeat(
        blockID: String,
        page: String,
        repeat: TaskRepeat,
        scope: Scope = Scope.FULL,
    ): BlockSummary {
        authorizeWrite(page, scope)
        return lock.withLock {
            val content = vault.read(page)
            val block = MarkdownParser.parse(content, page).blocks
                .firstOrNull { it.blockID == blockID && it.line > 0 }
                ?: throw EngineError(EngineError.Code.BLOCK_NOT_FOUND, "$page#$blockID")
            val lines = content.split("\n").toMutableList()
            val original = lines[block.line - 1]
            val suffix = METADATA_SUFFIX_REGEX.find(original)?.value.orEmpty()
            var base = original.removeSuffix(suffix).trimEnd()
            base = replaceMetadataToken(base, REPEAT_REGEX, "")
            if (repeat != TaskRepeat.NONE) base += " repeat:: ${repeat.marker}"
            lines[block.line - 1] = if (suffix.isEmpty()) base else "$base $suffix".trimEnd()
            writePageUnlocked(page, lines.joinToString("\n"))

            index.blockSummary(page, blockID)
                ?: throw EngineError(EngineError.Code.INDEX_FAILED, "repeat update not indexed")
        }
    }

    /** Sets or clears the local reminder time (`reminder:: HH:mm`) on a task. */
    fun setTaskReminder(
        blockID: String,
        page: String,
        time: String?,
        scope: Scope = Scope.FULL,
    ): BlockSummary {
        authorizeWrite(page, scope)
        if (time != null && !REMINDER_TIME_PATTERN.matches(time)) {
            throw EngineError(EngineError.Code.INVALID_QUERY, "invalid reminder time")
        }
        return lock.withLock {
            val content = vault.read(page)
            val block = MarkdownParser.parse(content, page).blocks
                .firstOrNull { it.blockID == blockID && it.line > 0 }
                ?: throw EngineError(EngineError.Code.BLOCK_NOT_FOUND, "$page#$blockID")
            val lines = content.split("\n").toMutableList()
            val original = lines[block.line - 1]
            val suffix = METADATA_SUFFIX_REGEX.find(original)?.value.orEmpty()
            var base = original.removeSuffix(suffix).trimEnd()
            base = replaceMetadataToken(base, REMINDER_REGEX, "")
            if (time != null) base += " reminder:: $time"
            lines[block.line - 1] = if (suffix.isEmpty()) base else "$base $suffix".trimEnd()
            writePageUnlocked(page, lines.joinToString("\n"))

            index.blockSummary(page, blockID)
                ?: throw EngineError(EngineError.Code.INDEX_FAILED, "reminder update not indexed")
        }
    }

    /** Moves one outline block and its descendants from Inbox to another page. */
    fun moveBlock(
        blockID: String,
        from: String,
        to: String,
        scope: Scope = Scope.FULL,
    ) {
        authorizeWrite(from, scope)
        authorizeWrite(to, scope)
        if (from == to) throw EngineError(EngineError.Code.INVALID_QUERY, "source and target are the same")
        lock.withLock {
            val sourceText = vault.read(from)
            val parsed = MarkdownParser.parse(sourceText, from)
            val block = parsed.blocks.firstOrNull { it.blockID == blockID }
                ?: throw EngineError(EngineError.Code.BLOCK_NOT_FOUND, "$from#^$blockID")
            val movedLineNumbers = mutableSetOf(block.line)
            parsed.blocks.filter { it.line > block.line && it.indent > block.indent }
                .forEach { movedLineNumbers += it.line }
            val sourceLines = sourceText.split("\n")
            val movedLines = movedLineNumbers.sorted().mapNotNull { line ->
                sourceLines.getOrNull(line - 1)
            }.map(::withExplicitID)
            if (movedLines.isEmpty()) throw EngineError(EngineError.Code.BLOCK_NOT_FOUND, blockID)
            val sourceRemaining = sourceLines.withIndex()
                .filter { it.index + 1 !in movedLineNumbers }
                .joinToString("\n") { it.value }

            val targetExisted = vault.exists(to)
            val targetOriginal = if (targetExisted) vault.read(to) else ""
            val targetBase = if (targetExisted) {
                targetOriginal
            } else if (to.startsWith("${vault.config.journalPathTemplate.substringBefore('{')}")) {
                "---\ntags: [journal]\ncreated: ${localDate()}\n---\n"
            } else {
                "---\ntags: []\n---\n"
            }
            val targetUpdated = targetBase.trimEnd() + "\n\n" + movedLines.joinToString("\n") + "\n"
            writePageUnlocked(to, targetUpdated)
            try {
                writePageUnlocked(from, sourceRemaining)
            } catch (error: Exception) {
                if (targetExisted) {
                    runCatching { writePageUnlocked(to, targetOriginal) }
                } else {
                    runCatching {
                        vault.remove(to)
                        index.removeNote(to)
                    }
                }
                throw error
            }
        }
    }

    /** Reorders a block and its descendants among siblings. Direction is -1 or 1. */
    fun reorderBlock(
        blockID: String,
        page: String,
        direction: Int,
        scope: Scope = Scope.FULL,
    ) {
        authorizeWrite(page, scope)
        if (direction !in setOf(-1, 1)) {
            throw EngineError(EngineError.Code.INVALID_QUERY, "direction must be -1 or 1")
        }
        lock.withLock {
            val text = vault.read(page)
            val parsed = MarkdownParser.parse(text, page)
            val block = parsed.blocks.firstOrNull { it.blockID == blockID && it.line > 0 }
                ?: throw EngineError(EngineError.Code.BLOCK_NOT_FOUND, "$page#^$blockID")
            val blockEnd = parsed.blocks
                .filter { it.line > block.line && it.indent > block.indent }
                .maxOfOrNull { it.line }
                ?: block.line
            val sibling = if (direction < 0) {
                parsed.blocks
                    .filter { it.line < block.line && it.indent == block.indent }
                    .maxByOrNull { it.line }
            } else {
                parsed.blocks
                    .filter { it.line > blockEnd && it.indent == block.indent }
                    .minByOrNull { it.line }
            } ?: return@withLock
            val siblingEnd = parsed.blocks
                .filter { it.line > sibling.line && it.indent > sibling.indent }
                .maxOfOrNull { it.line }
                ?: sibling.line
            val lines = text.split("\n").toMutableList()
            val blockStart = block.line - 1
            val siblingStart = sibling.line - 1
            val blockLines = lines.subList(blockStart, blockEnd).toList()
            val siblingLines = lines.subList(siblingStart, siblingEnd).toList()
            val reordered = if (direction < 0) {
                buildList {
                    addAll(lines.subList(0, siblingStart))
                    addAll(blockLines)
                    addAll(lines.subList(siblingEnd, blockStart))
                    addAll(siblingLines)
                    addAll(lines.subList(blockEnd, lines.size))
                }
            } else {
                buildList {
                    addAll(lines.subList(0, blockStart))
                    addAll(siblingLines)
                    addAll(lines.subList(blockEnd, siblingStart))
                    addAll(blockLines)
                    addAll(lines.subList(siblingEnd, lines.size))
                }
            }
            writePageUnlocked(page, reordered.joinToString("\n"))
        }
    }

    /** Deletes a block by moving it (and its descendants) into the monthly Archive page. */
    fun deleteBlock(blockID: String, from: String, scope: Scope = Scope.FULL) {
        authorizeWrite(from, scope)
        lock.withLock {
            val text = vault.read(from)
            val parsed = MarkdownParser.parse(text, from)
            val target = parsed.blocks.firstOrNull { it.blockID == blockID }
                ?: throw EngineError(EngineError.Code.BLOCK_NOT_FOUND, "$from#^$blockID")
            val removedLines = mutableSetOf(target.line)
            for (block in parsed.blocks) {
                if (block.line > target.line && block.indent > target.indent) removedLines.add(block.line)
            }

            val lines = text.split("\n")
            val remaining = lines.withIndex().filter { it.index + 1 !in removedLines }.map { it.value }
            val newBody = remaining.joinToString("\n")

            val archivePage = vault.archivePath()
            authorizeWrite(archivePage, scope)
            val archiveText = if (vault.exists(archivePage)) vault.read(archivePage) else ""
            val split = Frontmatter.split(archiveText)
            val archiveFM = if (split.first.lines.isEmpty())
                Frontmatter(listOf("tags: [archive]"))
            else split.first
            var archiveBody = split.second
            if (archiveBody.isNotEmpty() && !archiveBody.endsWith("\n")) archiveBody += "\n"
            for (lineNumber in removedLines.sorted()) {
                if (lineNumber - 1 < lines.size) {
                    archiveBody += withExplicitID(lines[lineNumber - 1]) + "\n"
                }
            }
            archiveBody += "来自 [[${from.removeSuffix(".md")}]] deletedAt:: ${localTimestamp()}\n"

            writePageUnlocked(archivePage, archiveFM.blockText + archiveBody)
            writePageUnlocked(from, newBody)
        }
    }

    /** Archives multiple selected blocks and their descendants in one write. */
    fun deleteBlocks(
        blockIDs: Collection<String>,
        from: String,
        scope: Scope = Scope.FULL,
    ) {
        authorizeWrite(from, scope)
        if (blockIDs.isEmpty()) return
        lock.withLock {
            val text = vault.read(from)
            val parsed = MarkdownParser.parse(text, from)
            val selected = parsed.blocks.filter { it.blockID in blockIDs }
            if (selected.isEmpty()) return@withLock
            val removedLines = mutableSetOf<Int>()
            selected.forEach { target ->
                removedLines += target.line
                parsed.blocks.filter { it.line > target.line && it.indent > target.indent }
                    .forEach { removedLines += it.line }
            }
            val lines = text.split("\n")
            val remaining = lines.withIndex()
                .filter { it.index + 1 !in removedLines }
                .joinToString("\n") { it.value }
            val archivePage = vault.archivePath()
            authorizeWrite(archivePage, scope)
            val archiveText = if (vault.exists(archivePage)) vault.read(archivePage) else ""
            val split = Frontmatter.split(archiveText)
            val archiveFM = if (split.first.lines.isEmpty()) {
                Frontmatter(listOf("tags: [archive]"))
            } else {
                split.first
            }
            var archiveBody = split.second
            if (archiveBody.isNotEmpty() && !archiveBody.endsWith("\n")) archiveBody += "\n"
            removedLines.sorted().forEach { lineNumber ->
                archiveBody += withExplicitID(lines.getOrNull(lineNumber - 1).orEmpty()) + "\n"
            }
            archiveBody += "来自 [[${from.removeSuffix(".md")}]] deletedAt:: ${localTimestamp()}\n"
            writePageUnlocked(archivePage, archiveFM.blockText + archiveBody)
            writePageUnlocked(from, remaining)
        }
    }

    /** Restores an archived block to a page (today's journal by default). */
    fun restoreBlock(
        blockID: String,
        from: String,
        to: String? = null,
        scope: Scope = Scope.FULL,
    ): BlockSummary {
        authorizeWrite(from, scope)
        val targetPage = to ?: vault.journalPath()
        authorizeWrite(targetPage, scope)

        return lock.withLock {
            val archiveText = vault.read(from)
            val parsed = MarkdownParser.parse(archiveText, from)
            val block = parsed.blocks.firstOrNull { it.blockID == blockID }
                ?: throw EngineError(EngineError.Code.BLOCK_NOT_FOUND, "$from#^$blockID")
            val lines = archiveText.split("\n")
            val removed = mutableSetOf(block.line)
            for (other in parsed.blocks) {
                if (other.line > block.line && other.indent > block.indent) removed.add(other.line)
            }
            // The provenance line "来自 [[page]]" is written immediately after the last block line.
            val lastRemoved = removed.maxOrNull()
            if (lastRemoved != null && lastRemoved < lines.size && lines[lastRemoved].startsWith("来自 [[")) {
                removed.add(lastRemoved + 1)
            }
            val remaining = lines.withIndex().filter { it.index + 1 !in removed }.map { it.value }
            writePageUnlocked(from, remaining.joinToString("\n"))

            val archivedBlockLines = removed.sorted().mapNotNull { lineNumber ->
                if (lineNumber - 1 < lines.size && !lines[lineNumber - 1].startsWith("来自 [["))
                    lines[lineNumber - 1]
                else null
            }
            val targetText = if (vault.exists(targetPage)) vault.read(targetPage) else ""
            val split = Frontmatter.split(targetText)
            val fm = if (split.first.lines.isEmpty())
                Frontmatter(listOf("tags: [journal]", "created: ${localDate()}"))
            else split.first
            var body = split.second
            if (body.isNotEmpty() && !body.endsWith("\n")) body += "\n"
            body += archivedBlockLines.joinToString("\n") + "\n"
            writePageUnlocked(targetPage, fm.blockText + body)

            index.blockSummary(targetPage, blockID)
                ?: throw EngineError(EngineError.Code.INDEX_FAILED, "restored block not indexed")
        }
    }

    // MARK: - Read API

    fun queryNotes(query: NoteQuery = NoteQuery(), scope: Scope = Scope.FULL): List<NoteSummary> =
        queries.queryNotes(query, scope)

    fun queryBlocks(query: BlockQuery = BlockQuery(), scope: Scope = Scope.FULL): List<BlockSummary> =
        queries.queryBlocks(query, scope)

    /**
     * L1 local FTS5 search (offline available). Trigram tokenizer supports CJK
     * substrings ≥3 chars. At most one hit per note; [limit] caps the number of
     * notes, not matching blocks.
     */
    fun searchText(text: String, scope: Scope = Scope.FULL, limit: Int = 50): List<SearchHit> =
        queries.searchText(text, scope, limit)

    fun backlinks(page: String, scope: Scope = Scope.FULL): List<LinkRef> =
        queries.backlinks(page, scope)

    fun backlinkContexts(page: String, scope: Scope = Scope.FULL): List<BacklinkContext> =
        queries.backlinkContexts(page, scope)

    fun outboundLinks(path: String, scope: Scope = Scope.FULL): List<LinkRef> {
        authorizeRead(path, scope)
        return queries.outboundLinks(path, scope)
    }

    /** Regular pages with neither incoming nor outgoing links. */
    fun orphanPages(scope: Scope = Scope.FULL): List<NoteSummary> = relations.orphanPages(scope)

    /** Link counts for every regular page, ordered by incoming-link importance. */
    fun pageRelations(scope: Scope = Scope.FULL): List<PageRelationStats> =
        relations.pageRelations(scope)

    fun allTags(scope: Scope = Scope.FULL): List<String> = relations.allTags(scope)

    /** Records attachment metadata without downloading or indexing file bytes (minimal mode). */
    fun recordAsset(asset: AssetRecord, scope: Scope = Scope.FULL) {
        asset.linkedFrom?.let { authorizeRead(it, scope) }
        locked { index.upsertAsset(asset) }
    }

    /** Copies an attachment into the vault, computes its hash and records its metadata. */
    fun importAsset(
        input: InputStream,
        path: String,
        name: String,
        mime: String? = null,
        linkedFrom: String? = null,
        scope: Scope = Scope.FULL,
    ): AssetRecord {
        authorizeWrite(path, scope)
        linkedFrom?.let { authorizeRead(it, scope) }
        val normalized = vault.normalize(path)

        return lock.withLock {
            val digest = MessageDigest.getInstance("SHA-256")
            input.use { source -> vault.writeBytes(DigestInputStream(source, digest), normalized) }
            val hash = digest.digest().joinToString("") { "%02x".format(it) }
            val asset = AssetRecord(
                path = normalized,
                name = name,
                hash = hash,
                mime = mime,
                size = vault.signature(normalized)?.size ?: 0,
                linkedFrom = linkedFrom,
            )
            try {
                index.upsertAsset(asset)
            } catch (e: Exception) {
                vault.remove(normalized)
                throw e
            }
            noteChanged()
            asset
        }
    }

    fun assets(linkedFrom: String? = null, scope: Scope = Scope.FULL): List<AssetRecord> =
        queries.assets(linkedFrom, scope)

    /** True when another note still references [assetPath] via a link or embed. */
    fun assetReferencedElsewhere(
        assetPath: String,
        excluding: String,
        scope: Scope = Scope.FULL,
    ): Boolean = queries.assetReferencedElsewhere(assetPath, excluding, scope)

    fun removeAsset(path: String, scope: Scope = Scope.FULL) {
        val normalized = vault.normalize(path)
        authorizeWrite(normalized, scope)
        lock.withLock {
            if (vault.exists(normalized)) vault.remove(normalized)
            index.removeAsset(normalized)
            noteChanged()
        }
    }

    /** Exports under the same lock as writes so the manifest sees one consistent vault. */
    fun exportVault(to: File): ExportManifest = lock.withLock { vault.export(to) }

    fun recoveryVersions(
        path: String,
        limit: Int = RecoveryStore.DEFAULT_MAX_PER_PAGE,
        scope: Scope = Scope.FULL,
    ): List<RecoveryVersion> {
        authorizeRead(path, scope)
        val normalized = vault.normalize(path)
        return lock.withLock { recovery.list(normalized, limit) }
    }

    /** Paths with local snapshots that can be offered to another device. */
    fun recoverablePaths(): List<String> = lock.withLock { recovery.allPaths() }

    /** Snapshot metadata including hashes and origin devices, for LAN history sync. */
    fun recoveryHistory(
        path: String,
        limit: Int = RecoveryStore.DEFAULT_MAX_PER_PAGE,
        scope: Scope = Scope.FULL,
    ): List<RecoveryVersion> {
        authorizeRead(path, scope)
        return lock.withLock { recovery.list(vault.normalize(path), limit) }
    }

    /** Reads one snapshot without changing the live note or creating another snapshot. */
    fun readRecoveryVersion(path: String, id: String, scope: Scope = Scope.FULL): String {
        authorizeRead(path, scope)
        return lock.withLock { recovery.read(vault.normalize(path), id) }
    }

    /** Stores a snapshot from another device without modifying the live note. */
    fun importRecoveryVersion(
        path: String,
        content: String,
        createdAt: Long,
        remoteDevice: String?,
        sourceId: String?,
        scope: Scope = Scope.FULL,
    ): RecoveryVersion {
        authorizeWrite(path, scope)
        val normalized = vault.normalize(path)
        return lock.withLock { recovery.import(normalized, content, createdAt, remoteDevice, sourceId) }
    }

    /**
     * Replaces vault files with a verified backup. The old vault is moved aside
     * first and restored automatically if staging or indexing fails.
     */
    fun replaceVaultContents(sourceRoot: File) = vaultRestore.replaceVaultContents(sourceRoot)

    /** Merges files from a recovery directory into the current vault and rebuilds the index. */
    fun restoreFilesFrom(sourceRoot: File) = vaultRestore.restoreFilesFrom(sourceRoot)

    /** Restores a bounded snapshot; the current page is snapshotted first. */
    fun restoreRecovery(
        path: String,
        revisionId: String,
        scope: Scope = Scope.FULL,
    ): String {
        authorizeRead(path, scope)
        authorizeWrite(path, scope)
        val normalized = vault.normalize(path)
        return vaultRestore.restoreRecovery(normalized, revisionId)
    }

    // MARK: - Private

    /**
     * Registers a callback fired after a successful note or asset mutation.
     * Listeners must return quickly (schedule work; do not block) because they
     * run synchronously with the mutation.
     */
    fun addChangeListener(listener: () -> Unit) {
        changeListeners.addIfAbsent(listener)
    }

    fun removeChangeListener(listener: () -> Unit) {
        changeListeners.remove(listener)
    }

    private fun noteChanged() {
        changeListeners.forEach { listener -> runCatching { listener() } }
    }

    private fun writePageUnlocked(path: String, content: String) {
        val previous = if (vault.exists(path)) vault.read(path) else null
        if (previous != null && previous != content) recovery.snapshot(path, previous)
        // Parse before touching disk so malformed input cannot replace a good file.
        val parsed = MarkdownParser.parse(content, path)
        try {
            vault.write(content, path)
            val signature = vault.signature(path)
                ?: throw EngineError(EngineError.Code.IO_FAILED, "cannot stat $path after write")
            index.replaceNote(path, signature, parsed)
            noteChanged()
        } catch (error: Exception) {
            // Keep file and index consistent if the index write fails.
            runCatching {
                if (previous != null) {
                    vault.write(previous, path)
                    val signature = vault.signature(path)
                    if (signature != null) index.replaceNote(path, signature, MarkdownParser.parse(previous, path))
                    else index.removeNote(path)
                } else {
                    if (vault.exists(path)) vault.remove(path)
                    index.removeNote(path)
                }
            }
            throw error
        }
    }

    private fun insertNextOccurrence(
        parsed: ParsedNote,
        block: ParsedBlock,
        lines: MutableList<String>,
        body: String,
        indent: String,
    ) {
        val nextDate = block.scheduled?.let { scheduled ->
            runCatching { block.repeat.nextDate(LocalDate.parse(scheduled)) }.getOrNull()
        } ?: return
        var repeatedBody = SCHEDULED_REGEX.replace(body, "scheduled:: $nextDate")
        repeatedBody = CREATED_REGEX.replace(repeatedBody, "").trim()
        repeatedBody = BLOCK_ID_SUFFIX_REGEX.replace(repeatedBody, "").trimEnd()
        val subtreeEnd = parsed.blocks
            .filter { it.line > block.line && it.indent > block.indent }
            .maxOfOrNull { it.line }
            ?: block.line
        lines.add(subtreeEnd, "$indent- [ ] $repeatedBody ^${newBlockID()}")
    }

    private fun <T> locked(block: () -> T): T = lock.withLock(block)
    internal fun <T> withEngineLock(block: () -> T): T = locked(block)
    internal fun writePageUnlockedInternal(path: String, content: String) =
        writePageUnlocked(path, content)

    private fun authorizeRead(path: String, scope: Scope) {
        val normalized = vault.normalize(path)
        if (!scope.canRead(normalized)) {
            throw EngineError(EngineError.Code.PATH_OUTSIDE_READ_SCOPE, "${scope.label}: $normalized")
        }
    }

    private fun authorizeWrite(path: String, scope: Scope) {
        val normalized = vault.normalize(path)
        if (!scope.canWrite(normalized)) {
            throw EngineError(EngineError.Code.PATH_OUTSIDE_WRITE_SCOPE, "${scope.label}: $normalized")
        }
    }

    companion object {
        private val METADATA_SUFFIX_REGEX =
            Regex("(\\s+created::\\s+\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2})?(\\s+\\^[A-Za-z0-9][A-Za-z0-9_-]*)?\\s*$")
        private val WIKI_LINK_REGEX = Regex("""(!?\[\[)([^\]\n]+)(]])""")
        private val DELETED_AT_MARKER = Regex("""deletedAt::\s*(\d{4}-\d{2}-\d{2}T\d{2}:\d{2})""")
        private val BLOCK_ID_ALPHABET = "abcdef0123456789"
        private val TASK_MARKER_REGEX = Regex("^(TODO|DOING|DONE|WAIT|CANCELED|CANCELLED)\\s+")
        private val SCHEDULED_REGEX = Regex(
            "(?:scheduled::\\s*|SCHEDULED:\\s*<)(\\d{4}-\\d{2}-\\d{2})>?",
            RegexOption.IGNORE_CASE,
        )
        private val PRIORITY_REGEX = Regex("priority::\\s*(low|medium|high)", RegexOption.IGNORE_CASE)
        private val REPEAT_REGEX = Regex("repeat::\\s*(daily|weekly|monthly)", RegexOption.IGNORE_CASE)
        private val REMINDER_REGEX = Regex("reminder::\\s*((?:[01]\\d|2[0-3]):[0-5]\\d)", RegexOption.IGNORE_CASE)
        private val REMINDER_TIME_PATTERN = Regex("(?:[01]\\d|2[0-3]):[0-5]\\d")
        private val CREATED_REGEX = Regex("created::\\s*\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}")
        private val BLOCK_ID_SUFFIX_REGEX = Regex("\\s+\\^[A-Za-z0-9][A-Za-z0-9_-]*\\s*$")
        private val BLOCK_ID_AT_END_REGEX = Regex("\\s\\^[A-Za-z0-9][A-Za-z0-9_-]*\\s*$")
        private val SCHEDULED_DATE_PATTERN = Regex("\\d{4}-\\d{2}-\\d{2}")
        private val HEADING_PREFIX_REGEX = Regex("^#{1,6}\\s+")

        private fun metadataSuffix(line: String): String =
            METADATA_SUFFIX_REGEX.find(line)?.value ?: ""
        /** Removes/replaces a metadata token without collapsing leading indentation. */
        private fun replaceMetadataToken(line: String, regex: Regex, replacement: String): String {
            val indent = line.takeWhile { it == ' ' || it == '\t' }
            val body = line.removePrefix(indent)
            return indent + regex.replace(body, replacement).replace(Regex("[ \t]+"), " ").trimEnd()
        }

        private fun metadataFor(block: ParsedBlock): String {
            val parts = mutableListOf<String>()
            block.scheduled?.let { parts.add("scheduled:: $it") }
            if (block.priority != TaskPriority.NONE) parts.add("priority:: ${block.priority.marker}")
            if (block.repeat != TaskRepeat.NONE) parts.add("repeat:: ${block.repeat.marker}")
            block.reminderTime?.let { parts.add("reminder:: $it") }
            block.created?.let { parts.add("created:: $it") }
            if (block.hasExplicitID) parts.add("^${block.blockID}")
            return if (parts.isEmpty()) "" else " " + parts.joinToString(" ")
        }


        private fun taskMarker(state: TaskState): String = when (state) {
            TaskState.TODO -> "[ ] "
            TaskState.DONE -> "[x] "
            TaskState.DOING -> "DOING "
            TaskState.WAITING -> "WAIT "
            TaskState.CANCELED -> "CANCELED "
            TaskState.NONE -> ""
        }

        private fun stripListMarker(text: String): String =
            text.removePrefix("- ").removePrefix("* ").removePrefix("+ ")

        /**
         * Removes a structural prefix that the UI may still carry from an active
         * draft (for example `- [ ] buy milk`), so edits do not duplicate the
         * Markdown marker on disk.
         */
        private fun stripStructuralPrefix(text: String, state: TaskState): String {
            var body = stripListMarker(text)
            val markers = when (state) {
                TaskState.TODO -> listOf("[ ] ", "TODO ")
                TaskState.DONE -> listOf("[x] ", "[X] ", "DONE ")
                TaskState.DOING -> listOf("DOING ")
                TaskState.WAITING -> listOf("WAIT ")
                TaskState.CANCELED -> listOf("CANCELED ")
                TaskState.NONE -> emptyList()
            }
            markers.firstOrNull { body.startsWith(it) }?.let { body = body.removePrefix(it) }
            return body
        }

        private fun newBlockID(): String =
            (0 until 6).map { BLOCK_ID_ALPHABET[Random.nextInt(BLOCK_ID_ALPHABET.length)] }.joinToString("")

        /** Promotes an implicit line to an addressable block by appending `^id` when absent. */
        private fun withExplicitID(line: String): String {
            if (line.isBlank()) return line
            if (BLOCK_ID_AT_END_REGEX.containsMatchIn(line)) return line
            return line.trimEnd() + " ^" + newBlockID()
        }

        private fun normalizeBlockText(text: String): String =
            text.replace("\r\n", "\n")
                .replace('\r', '\n')
                .split('\n')
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .joinToString(" ")

        /** Code keeps its internal newlines and indentation; only line endings are normalized. */
        private fun normalizeCodeText(text: String): String =
            text.replace("\r\n", "\n")
                .replace('\r', '\n')
                .trimEnd('\n')

        private fun rewriteWikiTargets(text: String, from: String, to: String): String {
            val oldStem = from.substringAfterLast('/').removeSuffix(".md")
            val newStem = to.substringAfterLast('/').removeSuffix(".md")
            return WIKI_LINK_REGEX.replace(text) { match ->
                val destination = match.groupValues[2]
                val aliasParts = destination.split("|", limit = 2)
                val reference = aliasParts[0]
                val alias = if (aliasParts.size == 2) "|${aliasParts[1]}" else ""
                val referenceParts = reference.split("#", limit = 2)
                val target = referenceParts[0].trim()
                if (target.isEmpty() || LinkRef.resolve(target) != from) {
                    match.value
                } else {
                    val fullPath = target.startsWith("pages/") ||
                        target.startsWith("journals/") ||
                        target.startsWith("Archive/")
                    val keepExtension = target.endsWith(".md")
                    val replacement = if (fullPath) {
                        to.removeSuffix(".md") + if (keepExtension) ".md" else ""
                    } else {
                        newStem
                    }
                    val suffix = if (referenceParts.size == 2) "#${referenceParts[1]}" else ""
                    match.groupValues[1] + replacement + suffix + alias + match.groupValues[3]
                }
            }
        }

        private fun purgeExpiredArchiveEntries(
            body: String,
            cutoff: Long,
        ): Pair<Int, String> {
            val lines = body.split("\n")
            val expired = mutableListOf<IntRange>()
            var entryStart = 0
            for ((index, line) in lines.withIndex()) {
                if (!line.startsWith("来自 [[")) continue
                val timestamp = DELETED_AT_MARKER.find(line)?.groupValues?.get(1)
                    ?.let(::parseTimestamp)
                if (timestamp != null && timestamp <= cutoff) {
                    expired.add(entryStart..index)
                }
                entryStart = index + 1
            }
            if (expired.isEmpty()) return 0 to body
            val expiredIndices = BooleanArray(lines.size)
            for (range in expired) {
                for (index in range) expiredIndices[index] = true
            }
            val remaining = lines.filterIndexed { index, _ -> !expiredIndices[index] }
            return expired.size to remaining.joinToString("\n")
        }

        private fun parseTimestamp(value: String): Long? = try {
            val formatter = SimpleDateFormat("yyyy-MM-dd'T'HH:mm", Locale.US)
            formatter.timeZone = TimeZone.getDefault()
            formatter.parse(value)?.time
        } catch (_: Exception) {
            null
        }

        private fun localDate(): String = format(Date(), "yyyy-MM-dd")
        private fun localTimestamp(): String = format(Date(), "yyyy-MM-dd'T'HH:mm")

        private fun format(date: Date, pattern: String): String {
            val formatter = SimpleDateFormat(pattern, Locale.US)
            formatter.timeZone = TimeZone.getDefault()
            return formatter.format(date)
        }
    }
}
