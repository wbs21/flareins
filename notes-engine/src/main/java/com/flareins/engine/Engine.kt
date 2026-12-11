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
    /**
     * The process-wide vault write lock. Every mutating method takes this
     * *before* the engine's own index lock so the engine can never hold the
     * index lock while waiting for a vault lock that a sync pass holds.
     */
    private val writeGate: VaultWriteLock = VaultWriteLock.NONE,
) : Closeable {
    val vault = if (backend == null) Vault(vaultRoot, config) else Vault(vaultRoot, config, backend)
    internal val index: IndexDatabase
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
    internal val queryOps: EngineQueries get() = queries
    internal val vaultRestoreOps: EngineVaultRestore get() = vaultRestore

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
        vaultWrite { writePageUnlocked(path, content) }
    }

    /**
     * Creates [path] only when no file exists yet. Returns false and writes
     * nothing otherwise, so a concurrent sync or screen cannot be overwritten
     * between an existence check and a create.
     */
    fun createNoteIfAbsent(path: String, content: String, scope: Scope = Scope.FULL): Boolean =
        vaultWrite {
            authorizeWrite(path, scope)
            val normalized = vault.normalize(path)
            if (vault.exists(normalized)) return@vaultWrite false
            writePageUnlocked(normalized, content)
            true
        }

    fun updateNote(path: String, content: String, scope: Scope = Scope.FULL) {
        authorizeWrite(path, scope)
        if (!vault.exists(path)) throw EngineError(EngineError.Code.NOTE_NOT_FOUND, path)
        vaultWrite { writePageUnlocked(path, content) }
    }

    /** Soft delete: records `deleted` and `deletedAt`, preserving all other fields. */
    fun deleteNote(path: String, scope: Scope = Scope.FULL) {
        authorizeWrite(path, scope)
        if (!vault.exists(path)) throw EngineError(EngineError.Code.NOTE_NOT_FOUND, path)
        vaultWrite {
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
        vaultWrite {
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
        vaultWrite {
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
        vaultWrite {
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
    ): Int = vaultWrite {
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

    // MARK: - Block operations (EngineBlockOps / EngineTaskOps)

    private val blocks by lazy { EngineBlockOps(this) }
    private val taskOps by lazy { EngineTaskOps(this) }

    /**
     * Appends one explicit outline block to a page (daily journal by default).
     *
     * Explicit blocks are the addressable kind: tasks, structured inserts and
     * paragraphs that need references/archive. They keep an Obsidian `^blockid`
     * but no per-block creation timestamp; the page date plus append order is
     * enough for the timeline.
     */
    fun appendBlock(text: String, page: String? = null, scope: Scope = Scope.FULL): BlockSummary =
        blocks.appendBlock(text, page, scope)

    /** Appends ordinary prose as a plain Markdown paragraph (`appendParagraph` docs on EngineBlockOps). */
    fun appendParagraph(text: String, page: String? = null, scope: Scope = Scope.FULL): BlockSummary =
        blocks.appendParagraph(text, page, scope)

    /** Inserts a plain prose paragraph directly after an existing block. */
    fun insertParagraphAfter(blockID: String, text: String, page: String, scope: Scope = Scope.FULL): BlockSummary =
        blocks.insertParagraphAfter(blockID, text, page, scope)

    /** Replaces a block's text, keeping its indent, task marker and metadata suffix. */
    fun updateBlock(blockID: String, page: String, text: String, scope: Scope = Scope.FULL): BlockSummary =
        blocks.updateBlock(blockID, page, text, scope)

    /** Removes an implicit paragraph from the page without archiving it. */
    fun deleteParagraph(blockID: String, page: String, scope: Scope = Scope.FULL) =
        blocks.deleteParagraph(blockID, page, scope)

    /** Changes a block's outline level by ±1 (Tab / Shift-Tab). Descendants follow. */
    fun indentBlock(blockID: String, page: String, delta: Int, scope: Scope = Scope.FULL): BlockSummary =
        blocks.indentBlock(blockID, page, delta, scope)

    /** Flips a task between TODO and DONE. */
    fun toggleTask(blockID: String, page: String, scope: Scope = Scope.FULL): BlockSummary =
        taskOps.toggleTask(blockID, page, scope)

    /** Marks a task DONE, logging a repeating task's next occurrence. */
    fun completeTask(blockID: String, page: String, scope: Scope = Scope.FULL): BlockSummary =
        taskOps.completeTask(blockID, page, scope)

    /** Sets or clears `scheduled:: YYYY-MM-DD` on a task. */
    fun scheduleBlock(blockID: String, page: String, date: String?, scope: Scope = Scope.FULL): BlockSummary =
        taskOps.scheduleBlock(blockID, page, date, scope)

    /** Sets or clears `priority:: low|medium|high` on a task. */
    fun setTaskPriority(blockID: String, page: String, priority: TaskPriority, scope: Scope = Scope.FULL): BlockSummary =
        taskOps.setTaskPriority(blockID, page, priority, scope)

    /** Sets or clears `repeat:: daily|weekly|monthly` on a task. */
    fun setTaskRepeat(blockID: String, page: String, repeat: TaskRepeat, scope: Scope = Scope.FULL): BlockSummary =
        taskOps.setTaskRepeat(blockID, page, repeat, scope)

    /** Sets or clears the local reminder time (`reminder:: HH:mm`) on a task. */
    fun setTaskReminder(blockID: String, page: String, time: String?, scope: Scope = Scope.FULL): BlockSummary =
        taskOps.setTaskReminder(blockID, page, time, scope)

    /** Moves a block (with its descendants) to another page, giving it an ID when implicit. */
    fun moveBlock(blockID: String, from: String, to: String, scope: Scope = Scope.FULL) =
        blocks.moveBlock(blockID, from, to, scope)

    /** Moves a block one position up (-1) or down (+1) among its siblings. */
    fun reorderBlock(blockID: String, page: String, direction: Int, scope: Scope = Scope.FULL) =
        blocks.reorderBlock(blockID, page, direction, scope)

    /** Archives a block (with its descendants) out of a page. */
    fun deleteBlock(blockID: String, from: String, scope: Scope = Scope.FULL) =
        blocks.deleteBlock(blockID, from, scope)

    /** Archives multiple selected blocks and their descendants in one write. */
    fun deleteBlocks(blockIDs: Collection<String>, from: String, scope: Scope = Scope.FULL) =
        blocks.deleteBlocks(blockIDs, from, scope)

    /** Restores an archived block to a page (today's journal by default). */
    fun restoreBlock(blockID: String, from: String, to: String? = null, scope: Scope = Scope.FULL): BlockSummary =
        blocks.restoreBlock(blockID, from, to, scope)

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

    // MARK: - Assets (EngineAssetOps)

    private val assetOps by lazy { EngineAssetOps(this) }

    /** Records attachment metadata without downloading or indexing file bytes (minimal mode). */
    fun recordAsset(asset: AssetRecord, scope: Scope = Scope.FULL) = assetOps.recordAsset(asset, scope)

    /** Copies an attachment into the vault, computes its hash and records its metadata. */
    fun importAsset(
        input: InputStream,
        path: String,
        name: String,
        mime: String? = null,
        linkedFrom: String? = null,
        scope: Scope = Scope.FULL,
    ): AssetRecord = assetOps.importAsset(input, path, name, mime, linkedFrom, scope)

    fun assets(linkedFrom: String? = null, scope: Scope = Scope.FULL): List<AssetRecord> =
        assetOps.assets(linkedFrom, scope)

    /** True when another note still references [assetPath] via a link or embed. */
    fun assetReferencedElsewhere(
        assetPath: String,
        excluding: String,
        scope: Scope = Scope.FULL,
    ): Boolean = assetOps.assetReferencedElsewhere(assetPath, excluding, scope)

    fun removeAsset(path: String, scope: Scope = Scope.FULL) = assetOps.removeAsset(path, scope)

    /** Exports under the same lock as writes so the manifest sees one consistent vault. */
    fun exportVault(to: File): ExportManifest = lock.withLock { vault.export(to) }

    // MARK: - Recovery (EngineRecoveryOps)

    private val recoveryOps by lazy { EngineRecoveryOps(this) }

    fun recoveryVersions(
        path: String,
        limit: Int = RecoveryStore.DEFAULT_MAX_PER_PAGE,
        scope: Scope = Scope.FULL,
    ): List<RecoveryVersion> = recoveryOps.recoveryVersions(path, limit, scope)

    /** Paths with local snapshots that can be offered to another device. */
    fun recoverablePaths(): List<String> = recoveryOps.recoverablePaths()

    /** Snapshot metadata including hashes and origin devices, for LAN history sync. */
    fun recoveryHistory(
        path: String,
        limit: Int = RecoveryStore.DEFAULT_MAX_PER_PAGE,
        scope: Scope = Scope.FULL,
    ): List<RecoveryVersion> = recoveryOps.recoveryHistory(path, limit, scope)

    /** Reads one snapshot without changing the live note or creating another snapshot. */
    fun readRecoveryVersion(path: String, id: String, scope: Scope = Scope.FULL): String =
        recoveryOps.readRecoveryVersion(path, id, scope)

    /** Stores a snapshot from another device without modifying the live note. */
    fun importRecoveryVersion(
        path: String,
        content: String,
        createdAt: Long,
        remoteDevice: String?,
        sourceId: String?,
        scope: Scope = Scope.FULL,
    ): RecoveryVersion =
        recoveryOps.importRecoveryVersion(path, content, createdAt, remoteDevice, sourceId, scope)

    /**
     * Replaces vault files with a verified backup. The old vault is moved aside
     * first and restored automatically if staging or indexing fails.
     */
    fun replaceVaultContents(sourceRoot: File) = recoveryOps.replaceVaultContents(sourceRoot)

    /** Merges files from a recovery directory into the current vault and rebuilds the index. */
    fun restoreFilesFrom(sourceRoot: File) = recoveryOps.restoreFilesFrom(sourceRoot)

    /** Restores a bounded snapshot; the current page is snapshotted first. */
    fun restoreRecovery(
        path: String,
        revisionId: String,
        scope: Scope = Scope.FULL,
    ): String = recoveryOps.restoreRecovery(path, revisionId, scope)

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

    internal fun noteChangedInternal() = noteChanged()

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

    private fun <T> locked(block: () -> T): T = lock.withLock(block)

    /**
     * Outer gate + inner index lock, in that order. Re-enters when the caller
     * already holds the gate (LAN sync, recovery restore), so the lock order is
     * always vault gate -> engine index lock.
     */
    internal fun <T> vaultWrite(block: () -> T): T = writeGate.withLockBlocking { locked(block) }
    internal fun <T> withEngineLock(block: () -> T): T = locked(block)
    internal fun writePageUnlockedInternal(path: String, content: String) =
        writePageUnlocked(path, content)

    internal fun authorizeRead(path: String, scope: Scope) {
        val normalized = vault.normalize(path)
        if (!scope.canRead(normalized)) {
            throw EngineError(EngineError.Code.PATH_OUTSIDE_READ_SCOPE, "${scope.label}: $normalized")
        }
    }

    internal fun authorizeWrite(path: String, scope: Scope) {
        val normalized = vault.normalize(path)
        if (!scope.canWrite(normalized)) {
            throw EngineError(EngineError.Code.PATH_OUTSIDE_WRITE_SCOPE, "${scope.label}: $normalized")
        }
    }

    companion object {
        internal val METADATA_SUFFIX_REGEX =
            Regex("(\\s+created::\\s+\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2})?(\\s+\\^[A-Za-z0-9][A-Za-z0-9_-]*)?\\s*$")
        private val WIKI_LINK_REGEX = Regex("""(!?\[\[)([^\]\n]+)(]])""")
        private val DELETED_AT_MARKER = Regex("""deletedAt::\s*(\d{4}-\d{2}-\d{2}T\d{2}:\d{2})""")
        internal val BLOCK_ID_ALPHABET = "abcdef0123456789"
        internal val TASK_MARKER_REGEX = Regex("^(TODO|DOING|DONE|WAIT|CANCELED|CANCELLED)\\s+")
        internal val SCHEDULED_REGEX = Regex(
            "(?:scheduled::\\s*|SCHEDULED:\\s*<)(\\d{4}-\\d{2}-\\d{2})>?",
            RegexOption.IGNORE_CASE,
        )
        internal val PRIORITY_REGEX = Regex("priority::\\s*(low|medium|high)", RegexOption.IGNORE_CASE)
        internal val REPEAT_REGEX = Regex("repeat::\\s*(daily|weekly|monthly)", RegexOption.IGNORE_CASE)
        internal val REMINDER_REGEX = Regex("reminder::\\s*((?:[01]\\d|2[0-3]):[0-5]\\d)", RegexOption.IGNORE_CASE)
        internal val REMINDER_TIME_PATTERN = Regex("(?:[01]\\d|2[0-3]):[0-5]\\d")
        internal val CREATED_REGEX = Regex("created::\\s*\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}")
        internal val BLOCK_ID_SUFFIX_REGEX = Regex("\\s+\\^[A-Za-z0-9][A-Za-z0-9_-]*\\s*$")
        internal val BLOCK_ID_AT_END_REGEX = Regex("\\s\\^[A-Za-z0-9][A-Za-z0-9_-]*\\s*$")
        internal val SCHEDULED_DATE_PATTERN = Regex("\\d{4}-\\d{2}-\\d{2}")
        internal val HEADING_PREFIX_REGEX = Regex("^#{1,6}\\s+")
        /** Removes/replaces a metadata token without collapsing leading indentation. */
        internal fun replaceMetadataToken(line: String, regex: Regex, replacement: String): String {
            val indent = line.takeWhile { it == ' ' || it == '\t' }
            val body = line.removePrefix(indent)
            return indent + regex.replace(body, replacement).replace(Regex("[ \t]+"), " ").trimEnd()
        }

        internal fun metadataFor(block: ParsedBlock): String {
            val parts = mutableListOf<String>()
            block.scheduled?.let { parts.add("scheduled:: $it") }
            if (block.priority != TaskPriority.NONE) parts.add("priority:: ${block.priority.marker}")
            if (block.repeat != TaskRepeat.NONE) parts.add("repeat:: ${block.repeat.marker}")
            block.reminderTime?.let { parts.add("reminder:: $it") }
            block.created?.let { parts.add("created:: $it") }
            if (block.hasExplicitID) parts.add("^${block.blockID}")
            return if (parts.isEmpty()) "" else " " + parts.joinToString(" ")
        }


        internal fun taskMarker(state: TaskState): String = when (state) {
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
        internal fun stripStructuralPrefix(text: String, state: TaskState): String {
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

        internal fun newBlockID(): String =
            (0 until 6).map { BLOCK_ID_ALPHABET[Random.nextInt(BLOCK_ID_ALPHABET.length)] }.joinToString("")

        /** Promotes an implicit line to an addressable block by appending `^id` when absent. */
        internal fun withExplicitID(line: String): String {
            if (line.isBlank()) return line
            if (BLOCK_ID_AT_END_REGEX.containsMatchIn(line)) return line
            return line.trimEnd() + " ^" + newBlockID()
        }

        internal fun normalizeBlockText(text: String): String =
            text.replace("\r\n", "\n")
                .replace('\r', '\n')
                .split('\n')
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .joinToString(" ")

        /** Code keeps its internal newlines and indentation; only line endings are normalized. */
        internal fun normalizeCodeText(text: String): String =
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

        internal fun localDate(): String = format(Date(), "yyyy-MM-dd")
        internal fun localTimestamp(): String = format(Date(), "yyyy-MM-dd'T'HH:mm")

        private fun format(date: Date, pattern: String): String {
            val formatter = SimpleDateFormat(pattern, Locale.US)
            formatter.timeZone = TimeZone.getDefault()
            return formatter.format(date)
        }
    }
}
