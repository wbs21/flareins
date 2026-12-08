package com.flareins.engine

import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import org.json.JSONArray
import java.io.Closeable
import java.util.Date

/**
 * Derived, rebuildable SQLite index. Never the source of truth; lives outside the vault.
 * FTS5 uses the `trigram` tokenizer so CJK substring search works offline (L1).
 * When the platform SQLite has no FTS5/trigram support we fall back to a Kotlin-side
 * LIKE search so all core features remain available.
 */
class IndexDatabase private constructor(private val db: SQLiteDatabase) : Closeable {

    /** True only when the trigram tokenizer is available; otherwise LIKE fallback is used. */
    private var ftsAvailable = false

    companion object {
        private const val SCHEMA_VERSION = "14"

        fun open(path: String): IndexDatabase {
            val db = SQLiteDatabase.openOrCreateDatabase(path, null)
            db.enableWriteAheadLogging()
            db.execSQL("PRAGMA foreign_keys=ON")
            val index = IndexDatabase(db)
            index.createSchema()
            index.migrateSchema()
            return index
        }

        private fun encodeTags(tags: List<String>): String {
            val array = JSONArray()
            tags.forEach { array.put(it) }
            return array.toString()
        }

        private fun decodeTags(text: String): List<String> = try {
            val array = JSONArray(text)
            (0 until array.length()).map { array.getString(it) }
        } catch (_: Exception) {
            text.split(",").map { it.trim() }.filter { it.isNotEmpty() }
        }

        private fun escapeLike(value: String): String = value
            .replace("\\", "\\\\")
            .replace("%", "\\%")
            .replace("_", "\\_")
    }

    // MARK: - Schema

    override fun close() = db.close()

    private fun createSchema() {
        val statements = listOf(
            """
            CREATE TABLE IF NOT EXISTS notes (
                path TEXT PRIMARY KEY,
                mtime INTEGER NOT NULL,
                size INTEGER NOT NULL,
                signature TEXT NOT NULL,
                title TEXT,
                aliases TEXT NOT NULL DEFAULT '[]',
                fmTitle TEXT,
                tags TEXT NOT NULL DEFAULT '[]',
                preview TEXT NOT NULL DEFAULT '',
                deleted INTEGER NOT NULL DEFAULT 0,
                created TEXT,
                firstImage TEXT,
                updatedAt REAL NOT NULL
            )
            """.trimIndent(),
            """
            CREATE TABLE IF NOT EXISTS blocks (
                rowID INTEGER PRIMARY KEY AUTOINCREMENT,
                blockID TEXT NOT NULL,
                path TEXT NOT NULL,
                line INTEGER NOT NULL,
                indent INTEGER NOT NULL,
                text TEXT NOT NULL,
                taskState INTEGER NOT NULL DEFAULT -1,
                created TEXT,
                scheduled TEXT,
                outline INTEGER NOT NULL DEFAULT 1,
                priority INTEGER NOT NULL DEFAULT 0,
                repeat INTEGER NOT NULL DEFAULT 0,
                reminder TEXT,
                parentID TEXT,
                tags TEXT NOT NULL DEFAULT '[]',
                code INTEGER NOT NULL DEFAULT 0,
                codeLanguage TEXT,
                UNIQUE(path, blockID)
            )
            """.trimIndent(),
            "CREATE INDEX IF NOT EXISTS blocks_path ON blocks(path)",
            """
            CREATE TABLE IF NOT EXISTS refs (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                sourcePath TEXT NOT NULL,
                sourceBlockID TEXT,
                targetPage TEXT NOT NULL,
                targetBlockID TEXT,
                targetHeading TEXT,
                kind TEXT NOT NULL,
                dangling INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent(),
            "CREATE INDEX IF NOT EXISTS refs_target ON refs(targetPage, targetBlockID)",
            "CREATE INDEX IF NOT EXISTS refs_source ON refs(sourcePath)",
            """
            CREATE TABLE IF NOT EXISTS links (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                sourcePath TEXT NOT NULL,
                targetPath TEXT NOT NULL,
                kind TEXT NOT NULL
            )
            """.trimIndent(),
            """
            CREATE TABLE IF NOT EXISTS tags (
                tag TEXT NOT NULL,
                path TEXT NOT NULL,
                blockID TEXT NOT NULL DEFAULT '',
                PRIMARY KEY(tag, path, blockID)
            )
            """.trimIndent(),
            """
            CREATE TABLE IF NOT EXISTS assets (
                path TEXT PRIMARY KEY,
                name TEXT NOT NULL,
                hash TEXT,
                mime TEXT,
                size INTEGER NOT NULL DEFAULT 0,
                linkedFrom TEXT
            )
            """.trimIndent(),
            """
            CREATE TABLE IF NOT EXISTS meta (
                key TEXT PRIMARY KEY,
                value TEXT NOT NULL
            )
            """.trimIndent(),
        )
        for (statement in statements) db.execSQL(statement)
        ensureColumn("blocks", "scheduled", "TEXT")
        ensureColumn("blocks", "outline", "INTEGER NOT NULL DEFAULT 1")
        ensureColumn("blocks", "priority", "INTEGER NOT NULL DEFAULT 0")
        ensureColumn("blocks", "repeat", "INTEGER NOT NULL DEFAULT 0")
        ensureColumn("blocks", "reminder", "TEXT")
        ensureColumn("blocks", "code", "INTEGER NOT NULL DEFAULT 0")
        ensureColumn("blocks", "codeLanguage", "TEXT")
        db.execSQL("CREATE INDEX IF NOT EXISTS blocks_scheduled ON blocks(scheduled)")

        // FTS5 trigram is required for offline CJK substring search. Older Android
        // SQLite builds may lack it; in that case all searches use a LIKE fallback.
        ftsAvailable = try {
            db.execSQL(
                "CREATE VIRTUAL TABLE IF NOT EXISTS fts USING fts5(blockID UNINDEXED, path UNINDEXED, content, tokenize='trigram')"
            )
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun ensureColumn(table: String, column: String, type: String) {
        val present = db.rawQuery("PRAGMA table_info($table)", null).use { cursor ->
            val index = cursor.getColumnIndex("name").takeIf { it >= 0 } ?: 1
            while (cursor.moveToNext()) {
                if (index >= 0 && cursor.getString(index) == column) return@use true
            }
            false
        }
        if (!present) {
            try {
                db.execSQL("ALTER TABLE $table ADD COLUMN $column $type")
            } catch (error: android.database.sqlite.SQLiteException) {
                // Robolectric's PRAGMA metadata can be stale; a duplicate column is already migrated.
                if (!error.message.orEmpty().contains("duplicate column", ignoreCase = true)) throw error
            }
        }
    }

    // MARK: - Meta

    fun getMeta(key: String): String? = queryOne("SELECT value FROM meta WHERE key = ?", arrayOf(key))?.use { it.str("value") }

    fun setMeta(key: String, value: String) {
        // INSERT OR REPLACE works on every Android SQLite version (UPSERT needs 3.24+).
        db.execSQL("INSERT OR REPLACE INTO meta(key, value) VALUES(?, ?)", arrayOf(key, value))
    }

    /** Adds columns introduced after the table was first created. */
    private fun migrateSchema() {
        val columns = mutableSetOf<String>()
        db.rawQuery("PRAGMA table_info(notes)", null)?.use { cursor ->
            var nameIndex = cursor.getColumnIndex("name")
            if (nameIndex < 0) nameIndex = 1
            while (cursor.moveToNext()) {
                cursor.getString(nameIndex)?.let { columns += it }
            }
        }
        if (!columns.contains("preview")) {
            runCatching {
                db.execSQL("ALTER TABLE notes ADD COLUMN preview TEXT NOT NULL DEFAULT ''")
            }
        }
        if (!columns.contains("firstImage")) {
            runCatching { db.execSQL("ALTER TABLE notes ADD COLUMN firstImage TEXT") }
        }
        if (!columns.contains("aliases")) {
            runCatching {
                db.execSQL("ALTER TABLE notes ADD COLUMN aliases TEXT NOT NULL DEFAULT '[]'")
            }
        }
        if (!columns.contains("fmTitle")) {
            runCatching { db.execSQL("ALTER TABLE notes ADD COLUMN fmTitle TEXT") }
        }
    }

    val isSchemaCompatible: Boolean get() = (getMeta("schemaVersion") ?: "") == SCHEMA_VERSION

    fun stampSchemaVersion() = setMeta("schemaVersion", SCHEMA_VERSION)

    // MARK: - Signatures (lazy sync)

    fun allSignatures(): Map<String, FileSignature> {
        val result = mutableMapOf<String, FileSignature>()
        query("SELECT path, signature FROM notes")?.use { cursor ->
            while (cursor.moveToNext()) {
                val signature = cursor.str("signature")?.let { FileSignature.parse(it) } ?: continue
                val path = cursor.str("path") ?: continue
                result[path] = signature
            }
        }
        return result
    }

    // MARK: - Write-through

    /** Replaces all indexed data for one page inside a single database transaction. */
    fun replaceNote(
        path: String,
        signature: FileSignature,
        parsed: ParsedNote,
        modifiedAt: Date = Date(),
    ) = transaction {
        deletePageData(path, removeAssets = false)

        db.execSQL(
            """
            INSERT INTO notes(path, mtime, size, signature, title, aliases, fmTitle, tags, preview, deleted, created, firstImage, updatedAt)
            VALUES(?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """.trimIndent(),
            arrayOf(
                path,
                signature.mtimeMs,
                signature.size,
                signature.text,
                parsed.title,
                encodeTags(parsed.frontmatter.aliases),
                parsed.frontmatterTitle,
                encodeTags(parsed.tags),
                notePreview(parsed.body),
                if (parsed.frontmatter.deleted) 1 else 0,
                parsed.frontmatter.created,
                parsed.firstImage,
                modifiedAt.time / 1000.0,
            ),
        )

        val blockIDs = mutableSetOf<String>()
        for (block in parsed.blocks) {
            db.execSQL(
                """
                INSERT INTO blocks(blockID, path, line, indent, text, taskState, created, scheduled, outline, priority, repeat, reminder, parentID, tags, code, codeLanguage)
                VALUES(?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """.trimIndent(),
                arrayOf(
                    block.blockID, path, block.line, block.indent, block.text,
                    block.taskState.raw, block.created, block.scheduled, if (block.isOutline) 1 else 0,
                    block.priority.raw, block.repeat.raw, block.reminderTime, block.parentBlockID,
                    encodeTags(block.tags), if (block.isCode) 1 else 0, block.codeLanguage,
                ),
            )
            blockIDs.add(block.blockID)
            val rowID = db.rawQuery("SELECT last_insert_rowid()", null).use {
                if (it.moveToFirst()) it.getLong(0) else 0L
            }
            if (ftsAvailable) {
                val searchable = block.text + " " + block.tags.joinToString(" ")
                db.execSQL(
                    "INSERT INTO fts(rowid, blockID, path, content) VALUES(?, ?, ?, ?)",
                    arrayOf(rowID, block.blockID, path, searchable),
                )
            }
            for (tag in block.tags) {
                db.execSQL(
                    "INSERT OR REPLACE INTO tags(tag, path, blockID) VALUES(?, ?, ?)",
                    arrayOf(tag, path, block.blockID),
                )
            }
        }

        val seenRaw = mutableSetOf<String>()
        for (block in parsed.blocks) {
            for (link in block.links) {
                if (!seenRaw.add(link.raw)) continue
                insertLink(link, path, block.blockID, blockIDs)
            }
        }
        for (link in parsed.links) {
            if (seenRaw.contains(link.raw)) continue
            insertLink(link, path, null, blockIDs)
        }
        for (tag in parsed.frontmatter.tags) {
            db.execSQL(
                "INSERT OR REPLACE INTO tags(tag, path, blockID) VALUES(?, ?, '')",
                arrayOf(tag, path),
            )
        }
        recomputeDangling(path)
    }

    fun removeNote(path: String) = transaction { deletePageData(path, removeAssets = true) }

    fun clearAll() = transaction {
        for (table in listOf("notes", "blocks", "refs", "links", "tags", "assets", "fts")) {
            try {
                db.execSQL("DELETE FROM $table")
            } catch (_: Exception) {
                // FTS table may be absent on platforms without FTS5.
            }
        }
    }

    // MARK: - Queries

    fun noteSummaries(query: NoteQuery, allowed: (String) -> Boolean): List<NoteSummary> {
        val column = when (query.sort) {
            NoteSort.UPDATED -> "updatedAt"
            NoteSort.CREATED -> "created"
            NoteSort.PATH -> "path"
        }
        val direction = if (query.ascending) "ASC" else "DESC"
        val conditions = mutableListOf<String>()
        val args = mutableListOf<String>()
        if (query.tag != null) {
            conditions.add("EXISTS (SELECT 1 FROM tags WHERE tags.path = notes.path AND tags.tag = ?)")
            args.add(query.tag)
        }
        if (query.pathPrefix != null) {
            conditions.add("path LIKE ? ESCAPE '\\'")
            args.add(escapeLike(query.pathPrefix) + "%")
        }
        if (!query.includeDeleted) conditions.add("deleted = 0")
        val where = if (conditions.isEmpty()) "" else "AND " + conditions.joinToString(" AND ")
        val sql = """
            SELECT path, title, aliases, fmTitle, tags, deleted, preview, created, updatedAt, firstImage
            FROM notes
            WHERE 1 = 1 $where
            ORDER BY $column $direction, path ASC
        """.trimIndent()
        val result = mutableListOf<NoteSummary>()
        query(sql, args.toTypedArray())?.use { cursor ->
            while (cursor.moveToNext()) {
                val path = cursor.str("path") ?: continue
                if (!allowed(path)) continue
                result.add(
                    NoteSummary(
                        path = path,
                        title = cursor.str("title"),
                        aliases = decodeTags(cursor.str("aliases") ?: "[]"),
                        frontmatterTitle = cursor.str("fmTitle"),
                        tags = decodeTags(cursor.str("tags") ?: "[]"),
                        deleted = cursor.int("deleted") == 1,
                        preview = cursor.str("preview") ?: "",
                        created = cursor.str("created"),
                        updatedAt = (cursor.dbl("updatedAt") * 1000).toLong(),
                        firstImage = cursor.str("firstImage"),
                    )
                )
            }
        }
        return result.drop(query.safeOffset).take(query.safeLimit)
    }

    fun blockSummaries(query: BlockQuery, allowed: (String) -> Boolean): List<BlockSummary> {
        val conditions = mutableListOf<String>()
        val args = mutableListOf<String>()
        if (query.tag != null) {
            conditions.add("EXISTS (SELECT 1 FROM tags t WHERE t.path = blocks.path AND t.blockID = blocks.blockID AND t.tag = ?)")
            args.add(query.tag)
        }
        if (query.path != null) {
            conditions.add("blocks.path = ?")
            args.add(query.path)
        }
        if (query.blockID != null) {
            conditions.add("blocks.blockID = ?")
            args.add(query.blockID)
        }
        if (query.taskState != null) {
            conditions.add("blocks.taskState = ?")
            args.add(query.taskState.raw.toString())
        }
        if (query.scheduledOn != null) {
            conditions.add("blocks.scheduled = ?")
            args.add(query.scheduledOn)
        }
        if (query.scheduledOnly) {
            conditions.add("blocks.scheduled IS NOT NULL")
        }
        val where = if (conditions.isEmpty()) "" else "AND " + conditions.joinToString(" AND ")
        val sql = """
            SELECT blocks.blockID, blocks.path, blocks.line, blocks.indent, blocks.text, blocks.taskState,
                   blocks.scheduled, blocks.outline, blocks.priority, blocks.repeat, blocks.reminder,
                   blocks.tags, blocks.code, blocks.codeLanguage
            FROM blocks
            JOIN notes n ON n.path = blocks.path AND n.deleted = 0
            WHERE 1 = 1 $where
            ORDER BY blocks.path ASC, blocks.line ASC
        """.trimIndent()
        val result = mutableListOf<BlockSummary>()
        query(sql, args.toTypedArray())?.use { cursor ->
            while (cursor.moveToNext()) {
                val path = cursor.str("path") ?: continue
                if (!allowed(path)) continue
                result.add(
                    BlockSummary(
                        blockID = cursor.str("blockID") ?: "",
                        path = path,
                        line = cursor.int("line"),
                        indent = cursor.int("indent"),
                        text = cursor.str("text") ?: "",
                        taskState = TaskState.fromRaw(cursor.int("taskState", -1)),
                        scheduled = cursor.str("scheduled"),
                        isOutline = cursor.int("outline", 1) != 0,
                        priority = TaskPriority.fromRaw(cursor.int("priority", 0)),
                        repeat = TaskRepeat.fromRaw(cursor.int("repeat", 0)),
                        reminderTime = cursor.str("reminder"),
                        tags = decodeTags(cursor.str("tags") ?: "[]"),
                        isCode = cursor.int("code", 0) != 0,
                        codeLanguage = cursor.str("codeLanguage"),
                    )
                )
            }
        }
        return result.drop(query.safeOffset).take(query.safeLimit)
    }

    /** All link references in one query, so relation stats avoid per-page scans. */
    fun allRefs(allowed: (String) -> Boolean): List<LinkRef> {
        val result = mutableListOf<LinkRef>()
        query("SELECT * FROM refs ORDER BY id")?.use { cursor ->
            while (cursor.moveToNext()) {
                val source = cursor.str("sourcePath") ?: continue
                if (!allowed(source)) continue
                result.add(
                    LinkRef(
                        sourcePath = source,
                        sourceBlockID = cursor.str("sourceBlockID"),
                        targetPage = cursor.str("targetPage") ?: "",
                        targetBlockID = cursor.str("targetBlockID"),
                        targetHeading = cursor.str("targetHeading"),
                        kind = LinkKind.fromRaw(cursor.str("kind")),
                        dangling = cursor.int("dangling") == 1,
                    ),
                )
            }
        }
        return result
    }

    /** Page path/title pairs without the NoteQuery 500-row cap. */
    fun notePaths(prefix: String, allowed: (String) -> Boolean): List<Pair<String, String?>> {
        val result = mutableListOf<Pair<String, String?>>()
        query(
            "SELECT path, title FROM notes WHERE path LIKE ? ESCAPE '\\' AND deleted = 0 ORDER BY path",
            arrayOf(escapeLike(prefix) + "%"),
        )?.use { cursor ->
            while (cursor.moveToNext()) {
                val path = cursor.str("path") ?: continue
                if (!allowed(path)) continue
                result.add(path to cursor.str("title"))
            }
        }
        return result
    }

    private fun scopeSql(column: String, prefixes: List<String>, args: MutableList<String>): String {
        if (prefixes.isEmpty() || prefixes.any { it.isEmpty() }) return ""
        val parts = prefixes.map { prefix ->
            args.add(prefix)
            args.add(escapeLike(prefix) + "/%")
            "($column = ? OR $column LIKE ? ESCAPE '\\')"
        }
        return "AND (" + parts.joinToString(" OR ") + ")"
    }

    fun search(
        text: String,
        allowed: (String) -> Boolean,
        readPrefixes: List<String> = emptyList(),
        limit: Int = 50,
    ): List<SearchHit> {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return emptyList()
        val max = limit.coerceAtLeast(1)
        val seenPaths = HashSet<String>()
        // Trigram FTS needs three characters; shorter queries fall back to LIKE.
        val useFts = ftsAvailable && trimmed.length >= 3

        val result = mutableListOf<SearchHit>()
        if (useFts) {
            // Quote the whole phrase: safe against FTS5 operators and works with trigram substrings.
            val pattern = "\"" + trimmed.replace("\"", "\"\"") + "\""
            val args = mutableListOf(pattern)
            val scope = scopeSql("path", readPrefixes, args)
            val sql = """
                SELECT blockID, path, content,
                       snippet(fts, 2, '‹', '›', '…', 12) AS snippet,
                       -bm25(fts) AS score
                FROM fts
                WHERE fts MATCH ? $scope
                ORDER BY bm25(fts) ASC
            """.trimIndent()
            query(sql, args.toTypedArray())?.use { cursor ->
                while (cursor.moveToNext()) {
                    val path = cursor.str("path") ?: continue
                    if (!allowed(path)) continue
                    // One hit per note: several matching blocks in one note must
                    // not crowd every other note out of the result cap.
                    if (!seenPaths.add(path)) continue
                    result.add(
                        SearchHit(
                            blockID = cursor.str("blockID") ?: "",
                            path = path,
                            text = cursor.str("content") ?: "",
                            snippet = cursor.str("snippet") ?: "",
                            score = cursor.dbl("score"),
                        )
                    )
                    if (result.size >= max) break
                }
            }
        } else {
            val pattern = "%" + escapeLike(trimmed.lowercase()) + "%"
            val args = mutableListOf(pattern, pattern)
            val scope = scopeSql("blocks.path", readPrefixes, args)
            val sql = """
                SELECT blocks.blockID, blocks.path AS path, blocks.text AS content, blocks.text AS snippet, 1.0 AS score
                FROM blocks
                JOIN notes n ON n.path = blocks.path AND n.deleted = 0
                WHERE (lower(blocks.text) LIKE ? ESCAPE '\' OR lower(blocks.tags) LIKE ? ESCAPE '\') $scope
                ORDER BY blocks.path ASC, blocks.line ASC
            """.trimIndent()
            query(sql, args.toTypedArray())?.use { cursor ->
                while (cursor.moveToNext()) {
                    val path = cursor.str("path") ?: continue
                    if (!allowed(path)) continue
                    if (!seenPaths.add(path)) continue
                    result.add(
                        SearchHit(
                            blockID = cursor.str("blockID") ?: "",
                            path = path,
                            text = cursor.str("content") ?: "",
                            snippet = cursor.str("snippet") ?: "",
                            score = cursor.dbl("score"),
                        )
                    )
                    if (result.size >= max) break
                }
            }
        }
        return result
    }

    fun backlinks(page: String, allowed: (String) -> Boolean): List<LinkRef> {
        val candidates = listOf(page, LinkRef.resolve(page), page.substringAfterLast('/')).distinct()
        val placeholders = candidates.joinToString(", ") { "?" }
        val result = mutableListOf<LinkRef>()
        query(
            "SELECT * FROM refs WHERE targetPage IN ($placeholders) ORDER BY id DESC",
            candidates.toTypedArray(),
        )?.use { cursor ->
            while (cursor.moveToNext()) {
                val source = cursor.str("sourcePath") ?: continue
                if (!allowed(source)) continue
                result.add(
                    LinkRef(
                        sourcePath = source,
                        sourceBlockID = cursor.str("sourceBlockID"),
                        targetPage = cursor.str("targetPage") ?: "",
                        targetBlockID = cursor.str("targetBlockID"),
                        targetHeading = cursor.str("targetHeading"),
                        kind = LinkKind.fromRaw(cursor.str("kind")),
                        dangling = cursor.int("dangling") == 1,
                    )
                )
            }
        }
        return result
    }

    fun outboundLinks(path: String, allowed: (String) -> Boolean): List<LinkRef> {
        val result = mutableListOf<LinkRef>()
        query("SELECT * FROM refs WHERE sourcePath = ? ORDER BY id", arrayOf(path))?.use { cursor ->
            while (cursor.moveToNext()) {
                val source = cursor.str("sourcePath") ?: continue
                if (!allowed(source)) continue
                result.add(
                    LinkRef(
                        sourcePath = source,
                        sourceBlockID = cursor.str("sourceBlockID"),
                        targetPage = cursor.str("targetPage") ?: "",
                        targetBlockID = cursor.str("targetBlockID"),
                        targetHeading = cursor.str("targetHeading"),
                        kind = LinkKind.fromRaw(cursor.str("kind")),
                        dangling = cursor.int("dangling") == 1,
                    )
                )
            }
        }
        return result
    }

    // MARK: - Assets (metadata only)

    fun upsertAsset(asset: AssetRecord) {
        db.execSQL(
            "INSERT OR REPLACE INTO assets(path, name, hash, mime, size, linkedFrom) VALUES(?, ?, ?, ?, ?, ?)",
            arrayOf(asset.path, asset.name, asset.hash, asset.mime, asset.size, asset.linkedFrom),
        )
    }

    fun reassignAssets(from: String, to: String) {
        db.execSQL("UPDATE assets SET linkedFrom = ? WHERE linkedFrom = ?", arrayOf(to, from))
    }

    fun assets(linkedFrom: String? = null): List<AssetRecord> {
        val cursor = if (linkedFrom != null) {
            query("SELECT * FROM assets WHERE linkedFrom = ? ORDER BY path", arrayOf(linkedFrom))
        } else {
            query("SELECT * FROM assets ORDER BY path")
        }
        val result = mutableListOf<AssetRecord>()
        cursor?.use {
            while (it.moveToNext()) {
                val path = it.str("path") ?: continue
                result.add(
                    AssetRecord(
                        path = path,
                        name = it.str("name") ?: "",
                        hash = it.str("hash"),
                        mime = it.str("mime"),
                        size = it.long("size"),
                        linkedFrom = it.str("linkedFrom"),
                    )
                )
            }
        }
        return result
    }

    fun removeAsset(path: String) {
        db.execSQL("DELETE FROM assets WHERE path = ?", arrayOf(path))
    }

    /**
     * True when a note other than [excluding] still points at [assetPath].
     * Wiki links/embeds land in `refs`; Markdown-style links are not indexed
     * there, so block text is scanned as a conservative fallback. A false
     * positive only keeps a file the user asked to delete, never the reverse.
     */
    fun assetReferencedElsewhere(
        assetPath: String,
        excluding: String,
        allowed: (String) -> Boolean,
    ): Boolean {
        val normalized = assetPath.removePrefix("./")
        val name = normalized.substringAfterLast('/')
        val candidates = linkedSetOf(normalized, name)
        val placeholders = candidates.joinToString(", ") { "?" }
        val refArgs = (listOf(excluding) + candidates).toTypedArray()
        val viaRefs = query(
            "SELECT sourcePath FROM refs WHERE sourcePath != ? AND targetPage IN ($placeholders)",
            refArgs,
        )?.use { cursor ->
            var found = false
            while (cursor.moveToNext()) {
                val source = cursor.str("sourcePath") ?: continue
                if (allowed(source)) {
                    found = true
                    break
                }
            }
            found
        } ?: false
        if (viaRefs) return true

        val patterns = candidates.map { "%" + escapeLike(it) + "%" }
        val clause = patterns.joinToString(" OR ") { "blocks.text LIKE ? ESCAPE '\\'" }
        val args = (listOf(excluding) + patterns).toTypedArray()
        return query(
            """
            SELECT blocks.path FROM blocks
            JOIN notes n ON n.path = blocks.path AND n.deleted = 0
            WHERE blocks.path != ? AND ($clause)
            """.trimIndent(),
            args,
        )?.use { cursor ->
            var found = false
            while (cursor.moveToNext()) {
                val source = cursor.str("path") ?: continue
                if (allowed(source)) {
                    found = true
                    break
                }
            }
            found
        } ?: false
    }

    fun allTags(allowed: (String) -> Boolean = { true }): List<String> {
        val result = sortedSetOf<String>()
        query(
            "SELECT t.tag, t.path FROM tags t JOIN notes n ON n.path = t.path AND n.deleted = 0 ORDER BY t.tag"
        )?.use { cursor ->
            while (cursor.moveToNext()) {
                val path = cursor.str("path") ?: continue
                if (allowed(path)) cursor.str("tag")?.let { result.add(it) }
            }
        }
        return result.toList()
    }

    fun blockExists(page: String, blockID: String): Boolean =
        queryOne("SELECT 1 FROM blocks WHERE path = ? AND blockID = ?", arrayOf(page, blockID))?.use { true } ?: false

    /** Targeted post-write lookup using the UNIQUE(path, blockID) index. */
    fun blockSummary(page: String, blockID: String): BlockSummary? {
        val sql = """
            SELECT blocks.blockID, blocks.path, blocks.line, blocks.indent, blocks.text, blocks.taskState,
                   blocks.scheduled, blocks.outline, blocks.priority, blocks.repeat, blocks.reminder,
                   blocks.tags, blocks.code, blocks.codeLanguage
            FROM blocks
            JOIN notes n ON n.path = blocks.path
            WHERE blocks.path = ? AND blocks.blockID = ?
        """.trimIndent()
        query(sql, arrayOf(page, blockID))?.use { cursor ->
            if (!cursor.moveToNext()) return null
            return BlockSummary(
                blockID = cursor.str("blockID") ?: "",
                path = page,
                line = cursor.int("line"),
                indent = cursor.int("indent"),
                text = cursor.str("text") ?: "",
                taskState = TaskState.fromRaw(cursor.int("taskState", -1)),
                scheduled = cursor.str("scheduled"),
                isOutline = cursor.int("outline", 1) != 0,
                priority = TaskPriority.fromRaw(cursor.int("priority", 0)),
                repeat = TaskRepeat.fromRaw(cursor.int("repeat", 0)),
                reminderTime = cursor.str("reminder"),
                tags = decodeTags(cursor.str("tags") ?: "[]"),
                isCode = cursor.int("code", 0) != 0,
                codeLanguage = cursor.str("codeLanguage"),
            )
        }
        return null
    }

    fun blockSummaryAtLine(page: String, line: Int): BlockSummary? {
        val sql = """
            SELECT blocks.blockID, blocks.path, blocks.line, blocks.indent, blocks.text, blocks.taskState,
                   blocks.scheduled, blocks.outline, blocks.priority, blocks.repeat, blocks.reminder,
                   blocks.tags, blocks.code, blocks.codeLanguage
            FROM blocks
            JOIN notes n ON n.path = blocks.path
            WHERE blocks.path = ? AND blocks.line = ?
        """.trimIndent()
        query(sql, arrayOf(page, line.toString()))?.use { cursor ->
            if (!cursor.moveToNext()) return null
            return BlockSummary(
                blockID = cursor.str("blockID") ?: "",
                path = page,
                line = cursor.int("line"),
                indent = cursor.int("indent"),
                text = cursor.str("text") ?: "",
                taskState = TaskState.fromRaw(cursor.int("taskState", -1)),
                scheduled = cursor.str("scheduled"),
                isOutline = cursor.int("outline", 1) != 0,
                priority = TaskPriority.fromRaw(cursor.int("priority", 0)),
                repeat = TaskRepeat.fromRaw(cursor.int("repeat", 0)),
                reminderTime = cursor.str("reminder"),
                tags = decodeTags(cursor.str("tags") ?: "[]"),
                isCode = cursor.int("code", 0) != 0,
                codeLanguage = cursor.str("codeLanguage"),
            )
        }
        return null
    }

    // MARK: - Private helpers

    /** Refreshes dangling flags for links pointing at a page whose content just changed. */
    private fun recomputeDangling(targetPage: String) {
        db.execSQL(
            """
            UPDATE refs SET dangling = CASE WHEN
                NOT EXISTS (SELECT 1 FROM notes n WHERE n.path = refs.targetPage AND n.deleted = 0)
                OR (refs.targetBlockID IS NOT NULL AND NOT EXISTS (
                    SELECT 1 FROM blocks b WHERE b.path = refs.targetPage AND b.blockID = refs.targetBlockID
                ))
            THEN 1 ELSE 0 END
            WHERE targetPage = ?
            """.trimIndent(),
            arrayOf(targetPage),
        )
    }

    private fun deletePageData(path: String, removeAssets: Boolean) {
        db.execSQL("DELETE FROM notes WHERE path = ?", arrayOf(path))
        db.execSQL("DELETE FROM blocks WHERE path = ?", arrayOf(path))
        db.execSQL("DELETE FROM refs WHERE sourcePath = ?", arrayOf(path))
        db.execSQL("DELETE FROM links WHERE sourcePath = ?", arrayOf(path))
        db.execSQL("DELETE FROM tags WHERE path = ?", arrayOf(path))
        if (removeAssets) db.execSQL("DELETE FROM assets WHERE linkedFrom = ?", arrayOf(path))
        recomputeDangling(path)
        if (ftsAvailable) db.execSQL("DELETE FROM fts WHERE path = ?", arrayOf(path))
    }

    private fun insertLink(
        link: ParsedLink,
        sourcePath: String,
        sourceBlockID: String?,
        knownBlockIDs: Set<String>,
    ) {
        val targetPage = LinkRef.resolve(link.target)
        var kind = if (link.isEmbed) LinkKind.EMBED else LinkKind.WIKI
        if (link.blockID != null) kind = LinkKind.BLOCK
        else if (link.heading != null) kind = LinkKind.HEADING

        val targetExists = queryOne("SELECT 1 FROM notes WHERE path = ?", arrayOf(targetPage))?.use { true } ?: false
        val blockExists = link.blockID?.let { blockID ->
            val foundInTarget = queryOne(
                "SELECT 1 FROM blocks WHERE path = ? AND blockID = ?",
                arrayOf(targetPage, blockID),
            )?.use { true } ?: false
            // Synthetic IDs are only known for the source page being indexed.
            foundInTarget || (targetPage == sourcePath && knownBlockIDs.contains(blockID))
        } ?: true
        val dangling = !(targetExists && blockExists)

        db.execSQL(
            """
            INSERT INTO refs(sourcePath, sourceBlockID, targetPage, targetBlockID, targetHeading, kind, dangling)
            VALUES(?, ?, ?, ?, ?, ?, ?)
            """.trimIndent(),
            arrayOf(
                sourcePath, sourceBlockID, targetPage, link.blockID, link.heading,
                kind.raw, if (dangling) 1 else 0,
            ),
        )
        val resolvedPath = LinkRef(
            sourcePath = sourcePath,
            sourceBlockID = sourceBlockID,
            targetPage = link.target,
            targetBlockID = link.blockID,
            targetHeading = link.heading,
            kind = kind,
            dangling = dangling,
        ).resolvedTargetPath
        db.execSQL(
            "INSERT INTO links(sourcePath, targetPath, kind) VALUES(?, ?, ?)",
            arrayOf(sourcePath, resolvedPath, kind.raw),
        )
    }

    private inline fun transaction(block: () -> Unit) {
        db.beginTransaction()
        try {
            block()
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    private fun query(sql: String, args: Array<String>? = null): Cursor? =
        try {
            db.rawQuery(sql, args ?: emptyArray())
        } catch (error: Exception) {
            android.util.Log.e("FlareInsIndex", "Query failed: $sql", error)
            null
        }

    private fun queryOne(sql: String, args: Array<String>): Cursor? = query(sql, args)?.let { cursor ->
        if (cursor.moveToFirst()) cursor else {
            cursor.close()
            null
        }
    }
}

private val PREVIEW_WIKI_EMBED = Regex("""!\[\[[^\]]*]]""")
private val PREVIEW_MD_IMAGE = Regex("""!\[[^\]]*]\([^)]*\)""")

/** First two readable body lines for list previews; derived, never written to Markdown. */
private fun notePreview(raw: String): String = Frontmatter.split(raw).second
    .lineSequence()
    .map { it.trim() }
    .filter { line ->
        line.isNotEmpty() &&
            !line.startsWith("```") && !line.startsWith("~~~") &&
            !line.startsWith("---")
    }
    .map { line ->
        line.replace(Regex("^([-*+]|#{1,6}|>)\\s*"), "")
            .replace(PREVIEW_WIKI_EMBED, "")
            .replace(PREVIEW_MD_IMAGE, "")
            .replace(Regex("\\^[^\\s]+\\s*$"), "")
            .replace(Regex("\\s*(created|scheduled|reminder|priority|repeat)::[^\\s]+"), "")
            .replace(Regex("\\[\\[([^\\]|]+)(\\|[^\\]]+)?\\]\\]")) { it.groupValues[1] }
            .replace(Regex("(?<![\\w/])#[\\p{L}\\p{N}_/-]+"), "")
            .replace(Regex("[*_`~]"), "")
            .trim()
            .take(160)
    }
    .filter { it.isNotEmpty() }
    .take(2)
    .joinToString("\n")

// MARK: - Cursor helpers

private fun Cursor.str(name: String): String? {
    val index = getColumnIndex(name)
    return if (index < 0 || isNull(index)) null else getString(index)
}

private fun Cursor.int(name: String, default: Int = 0): Int {
    val index = getColumnIndex(name)
    return if (index < 0 || isNull(index)) default else getInt(index)
}

private fun Cursor.long(name: String, default: Long = 0): Long {
    val index = getColumnIndex(name)
    return if (index < 0 || isNull(index)) default else getLong(index)
}

private fun Cursor.dbl(name: String, default: Double = 0.0): Double {
    val index = getColumnIndex(name)
    return if (index < 0 || isNull(index)) default else getDouble(index)
}
