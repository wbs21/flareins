package com.rrajath.grove.settings.backup

import android.content.ContentResolver
import androidx.core.net.toUri
import android.provider.DocumentsContract
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * The few document operations [SafBackupWriter] needs, over string URIs so the
 * write/fallback logic runs in plain JVM tests. [SafBackupDocuments] in the app.
 */
interface BackupDocuments {
    /**
     * The backup document directly inside [treeUri]: [name] itself or a copy the provider
     * renamed on create (`name (1).zip`), whichever was modified last (see
     * [SafBackupWriter.bestMatch]). Null when there's none.
     */
    suspend fun find(treeUri: String, name: String): String?

    /** Create [name] in [treeUri]; the provider may pick a different name. Null when it refuses. */
    suspend fun create(treeUri: String, name: String, mime: String = "application/zip"): String?

    /** Throws when the provider refuses [mode] or the document is gone. */
    suspend fun open(docUri: String, mode: String): OutputStream

    /** All direct child documents, newest first is not guaranteed. */
    suspend fun list(treeUri: String): List<SafBackupWriter.Companion.Entry>

    /** Build the document URI for a child id returned by [list]/[find]. */
    suspend fun documentUri(treeUri: String, id: String): String

    /** Open a document for streaming reads. */
    suspend fun openInput(docUri: String): InputStream

    /** Read the full document bytes. */
    suspend fun read(docUri: String): ByteArray

    /** False when the provider can't (Seafile has no delete). */
    suspend fun remove(docUri: String): Boolean
}

/**
 * Writes full zip snapshots and content-addressed incremental manifests into the
 * automatic-backup folder.
 *
 * Full zips always open with "wt" (write + truncate): on Android 10+ some
 * providers don't truncate on bare "w", which would leave a stale tail and
 * corrupt the zip. Incremental objects are written once by SHA-256 name and
 * shared by every manifest that references them.
 */
class SafBackupWriter(
    private val docs: BackupDocuments,
    /** `<app name>-backup.zip`, from [fileNameFor]. */
    val fileName: String,
) : BackupWriter {
    private val baseName = fileName.removeSuffix(".zip")
    private val fullBaseName = baseName.removeSuffix("-backup") + "-full"
    private val fullName = Regex(
        "^" + Regex.escape(fullBaseName) + """-\d{8}-\d{6}(?: \(\d+\))?(?:-\d+)?\.zip$""",
    )
    // 1.3 and earlier stored full snapshots as `<app>-backup-<timestamp>.zip`
    // (or one `<app>-backup.zip`). Keep them as restore points but never prune
    // them automatically.
    private val legacyVersionedName = Regex(
        "^" + Regex.escape(baseName) + """-\d{8}-\d{6}(?: \(\d+\))?(?:-\d+)?\.zip$""",
    )
    private val manifestName = Regex(
        """^flareins-manifest-\d{8}-\d{6}(?: \(\d+\))?(?:-\d+)?\.json$""",
    )
    private val objectName = Regex("""^flareins-obj-[0-9a-f]{64}$""")

    /** Folder tree URI to its backup document URI, from the last successful write. */
    @Volatile
    private var cached: Pair<String, String>? = null

    override suspend fun writeIncremental(treeUri: String, zipBytes: ByteArray, at: Long): Result<Unit> =
        runIncremental(TAG, "incremental backup write failed") { // i18n: log line
            writeIncrementalEntries(treeUri, at) { visit ->
                unzipEntries(zipBytes).forEach { (path, bytes) -> visit(path, bytes) }
                true
            }
        }

    override suspend fun writeIncrementalStreamed(
        treeUri: String,
        at: Long,
        entries: suspend (BackupEntryVisitor) -> Boolean,
    ): Result<Unit> = runIncremental(TAG, "streamed incremental backup write failed") { // i18n: log line
        writeIncrementalEntries(treeUri, at, entries)
    }

    private suspend fun runIncremental(
        tag: String,
        message: String,
        block: suspend () -> Unit,
    ): Result<Unit> = try {
        block()
        Result.success(Unit)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(tag, message, e)
        Result.failure(e)
    }

    private suspend fun writeIncrementalEntries(
        treeUri: String,
        at: Long,
        entries: suspend (BackupEntryVisitor) -> Boolean,
    ) {
        val existing = docs.list(treeUri).mapTo(mutableSetOf()) { it.name }
        val created = mutableListOf<String>()
        try {
            val files = JSONObject()
            val consumed = entries { path, bytes ->
                val hash = sha256(bytes)
                val name = "flareins-obj-$hash"
                if (name !in existing) {
                    val doc = docs.create(treeUri, name, "application/octet-stream")
                        ?: throw IOException("can't create $name")
                    created += doc
                    try {
                        docs.open(doc, "w").use { it.write(bytes) }
                    } catch (e: Exception) {
                        runCatching { docs.remove(doc) }
                        created.remove(doc)
                        throw e
                    }
                    existing += name
                }
                files.put(path, hash)
            }
            if (!consumed) throw IOException("backup content unavailable")
            val manifest = JSONObject()
                .put("schema", 1)
                .put("format", 1)
                .put("createdAt", at)
                .put("files", files)
            var name = "flareins-manifest-${timestamp(at)}.json"
            var suffix = 2
            while (name in existing) {
                name = "flareins-manifest-${timestamp(at)}-$suffix.json"
                suffix++
            }
            val doc = docs.create(treeUri, name, "application/json")
                ?: throw IOException("can't create $name")
            try {
                docs.open(doc, "wt").use { it.write(manifest.toString(2).toByteArray(Charsets.UTF_8)) }
            } catch (e: Exception) {
                runCatching { docs.remove(doc) }
                throw e
            }
        } catch (e: Exception) {
            // A failed manifest must not leave newly written objects behind.
            created.forEach { runCatching { docs.remove(it) } }
            throw e
        }
    }

    override suspend fun pruneIncremental(treeUri: String, keep: Int): Int {
        val entries = docs.list(treeUri)
        val manifests = entries.filter { manifestName.matches(it.name) }
            .sortedWith(compareByDescending<Entry> { it.lastModified }.thenByDescending { it.name })
        var removed = 0
        manifests.drop(keep.coerceAtLeast(1)).forEach { entry ->
            val uri = runCatching { docs.documentUri(treeUri, entry.id) }.getOrNull() ?: return@forEach
            if (docs.remove(uri)) removed++
        }
        // Re-list after deletion: a provider may refuse a delete, and that
        // manifest still references its objects. Do not GC if a retained
        // manifest cannot be read, or we could break a backup point.
        val retained = docs.list(treeUri).filter { manifestName.matches(it.name) }
        val referenced = mutableSetOf<String>()
        for (entry in retained) {
            val parsed = runCatching {
                val uri = docs.documentUri(treeUri, entry.id)
                JSONObject(String(docs.read(uri), Charsets.UTF_8))
                    .optJSONObject("files")
                    ?.let { files -> files.keys().forEach { path -> referenced += files.optString(path) } }
            }
            if (parsed.isFailure) return removed
        }
        entries.filter { objectName.matches(it.name) }.forEach { entry ->
            val hash = entry.name.removePrefix("flareins-obj-")
            if (hash in referenced) return@forEach
            val uri = runCatching { docs.documentUri(treeUri, entry.id) }.getOrNull() ?: return@forEach
            if (docs.remove(uri)) removed++
        }
        return removed
    }

    override suspend fun pruneFull(treeUri: String, keep: Int): Int {
        val full = docs.list(treeUri)
            .filter { fullName.matches(it.name) }
            .sortedWith(compareByDescending<Entry> { it.lastModified }.thenByDescending { it.name })
        var removed = 0
        full.drop(keep.coerceAtLeast(1)).forEach { entry ->
            val uri = runCatching { docs.documentUri(treeUri, entry.id) }.getOrNull() ?: return@forEach
            if (docs.remove(uri)) removed++
        }
        return removed
    }

    override suspend fun points(treeUri: String): List<BackupPoint> {
        val points = mutableListOf<BackupPoint>()
        docs.list(treeUri).forEach { entry ->
            val kind = when {
                manifestName.matches(entry.name) -> BackupPointKind.INCREMENTAL
                entry.name == fileName ||
                    fullName.matches(entry.name) ||
                    legacyVersionedName.matches(entry.name) -> BackupPointKind.FULL
                else -> null
            } ?: return@forEach
            val uri = runCatching { docs.documentUri(treeUri, entry.id) }.getOrNull() ?: return@forEach
            points += BackupPoint(uri, entry.name, kind, pointTime(entry.name, entry.lastModified))
        }
        return points.sortedWith(
            compareByDescending<BackupPoint> { it.createdAt }.thenByDescending { it.name },
        )
    }

    override suspend fun health(
        treeUri: String,
        points: List<BackupPoint>,
    ): Map<String, BackupPointHealth> = runCatching {
        val entries = docs.list(treeUri)
        val names = entries.mapTo(mutableSetOf()) { it.name }
        points.associate { point ->
            point.id to when (point.kind) {
                BackupPointKind.FULL -> if (point.name !in names) {
                    BackupPointHealth.MISSING
                } else {
                    runCatching {
                        docs.openInput(point.id).use { input ->
                            ZipInputStream(input).use { zip ->
                                if (zip.nextEntry == null) {
                                    BackupPointHealth.MISSING
                                } else {
                                    BackupPointHealth.AVAILABLE
                                }
                            }
                        }
                    }.getOrDefault(BackupPointHealth.MISSING)
                }
                BackupPointKind.INCREMENTAL -> runCatching {
                    val files = JSONObject(String(docs.read(point.id), Charsets.UTF_8))
                        .optJSONObject("files")
                    val referenced = files?.keys()?.asSequence()?.map { files.optString(it) }?.toList()
                    when {
                        referenced.isNullOrEmpty() -> BackupPointHealth.MISSING
                        referenced.all { names.contains("flareins-obj-$it") } -> BackupPointHealth.AVAILABLE
                        else -> BackupPointHealth.MISSING
                    }
                }.getOrDefault(BackupPointHealth.MISSING)
            }
        }
    }.getOrDefault(points.associate { it.id to BackupPointHealth.UNKNOWN })

    override suspend fun readPoint(treeUri: String, point: BackupPoint): ByteArray? = runCatching {
        ByteArrayOutputStream().use { output ->
            if (!copyPointTo(treeUri, point, output)) return null
            output.toByteArray()
        }
    }.getOrNull()

    override suspend fun copyPointTo(
        treeUri: String,
        point: BackupPoint,
        output: OutputStream,
    ): Boolean = runCatching {
        when (point.kind) {
            BackupPointKind.FULL -> docs.openInput(point.id).use { it.copyTo(output) }
            BackupPointKind.INCREMENTAL -> materializeManifest(treeUri, point.id, output)
        }
        true
    }.getOrDefault(false)

    private suspend fun materializeManifest(
        treeUri: String,
        manifestUri: String,
        output: OutputStream,
    ) {
        val manifest = JSONObject(String(docs.read(manifestUri), Charsets.UTF_8))
        val files = manifest.optJSONObject("files") ?: return
        val objects = docs.list(treeUri).associateBy { it.name }
        ZipOutputStream(output).use { zip ->
            files.keys().forEach { path ->
                val hash = files.optString(path)
                val objectEntry = objects["flareins-obj-$hash"]
                    ?: throw IOException("missing object $hash")
                val objectUri = docs.documentUri(treeUri, objectEntry.id)
                zip.putNextEntry(ZipEntry(path))
                docs.openInput(objectUri).use { it.copyTo(zip) }
                zip.closeEntry()
            }
        }
    }

    private fun unzipEntries(bytes: ByteArray): List<Pair<String, ByteArray>> {
        val result = mutableListOf<Pair<String, ByteArray>>()
        ZipInputStream(bytes.inputStream()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (entry.isDirectory || entry.name == "backup-manifest.json") continue
                result += entry.name to zip.readBytes()
            }
        }
        return result
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    /** Timestamp encoded in a backup file name; provider mtimes are often missing or rounded. */
    private fun pointTime(name: String, fallback: Long): Long {
        val stamp = Regex("""(\d{8}-\d{6})""").find(name)?.groupValues?.get(1) ?: return fallback
        return runCatching {
            SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).parse(stamp)?.time ?: fallback
        }.getOrDefault(fallback)
    }

    /** The backup file in [treeUri], or null when there's none. Used by Restore. */
    suspend fun find(treeUri: String): String? = docs.find(treeUri, fileName)

    override suspend fun exists(treeUri: String): Boolean {
        val entries = docs.list(treeUri)
        return entries.any {
            it.name == fileName ||
                fullName.matches(it.name) ||
                legacyVersionedName.matches(it.name) ||
                manifestName.matches(it.name)
        }
    }

    override suspend fun writeVersionedStreamed(
        treeUri: String,
        at: Long,
        write: suspend (OutputStream) -> Boolean,
    ): Result<Unit> {
        val name = "${fullBaseName}-${timestamp(at)}.zip"
        return try {
            val doc = create(treeUri, name) ?: throw IOException("can't create $name")
            try {
                docs.open(doc, "wt").use { output ->
                    if (!write(output)) throw IOException("backup content unavailable")
                }
            } catch (e: Exception) {
                runCatching { docs.remove(doc) }
                throw e
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "streamed full backup write failed", e)
            Result.failure(e)
        }
    }

    override suspend fun writeVersioned(treeUri: String, bytes: ByteArray, at: Long): Result<Unit> {
        val name = "${fullBaseName}-${timestamp(at)}.zip"
        return try {
            val doc = create(treeUri, name) ?: throw IOException("can't create $name")
            if (!tryWrite(doc, "wt", bytes)) {
                docs.remove(doc)
                throw IOException("can't write $name")
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "versioned backup write failed", e)
            Result.failure(e)
        }
    }

    override suspend fun write(treeUri: String, bytes: ByteArray): Result<Unit> {
        cached?.takeIf { it.first == treeUri }?.second?.let { doc ->
            if (tryWrite(doc, "wt", bytes)) return Result.success(Unit)
            // Gone or moved: resolve once more below.
            cached = null
        }
        return try {
            val doc = find(treeUri) ?: create(treeUri) ?: throw IOException("can't create $fileName")
            if (tryWrite(doc, "wt", bytes)) {
                cached = treeUri to doc
                return Result.success(Unit)
            }
            if (!docs.remove(doc)) throw IOException("provider supports neither truncate nor remove")
            val fresh = create(treeUri) ?: throw IOException("can't recreate $fileName")
            docs.open(fresh, "w").use { it.write(bytes) }
            cached = treeUri to fresh
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "automatic backup write failed", e)
            Result.failure(e)
        }
    }

    private suspend fun create(treeUri: String, name: String = fileName): String? =
        docs.create(treeUri, name, "application/zip")

    private fun timestamp(at: Long): String =
        SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date(at))

    private suspend fun tryWrite(doc: String, mode: String, bytes: ByteArray): Boolean = try {
        docs.open(doc, mode).use { it.write(bytes) }
        true
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.i(TAG, "open($mode) failed on $doc", e)
        false
    }

    companion object {
        /** One child document of the backup folder, as [bestMatch] weighs it. */
        data class Entry(val id: String, val name: String, val lastModified: Long)

        /**
         * The backup among [entries]: [fileName] or a provider-renamed copy of it
         * ("flareins-backup (1).zip", made when a create raced a stale listing), the most
         * recently modified first, an exact name winning a tie. Writes go to whichever doc
         * was resolved, so the newest one holds the latest backup.
         */
        fun bestMatch(fileName: String, entries: List<Entry>): Entry? {
            val stem = fileName.substringBeforeLast('.', fileName)
            val extension = fileName.substringAfterLast('.', "")
            val renamed = Regex("^" + Regex.escape(stem) + """ \(\d+\)\.""" + Regex.escape(extension) + "$")
            return entries
                .filter { it.name == fileName || renamed.matches(it.name) }
                .maxWithOrNull(compareBy<Entry>({ it.lastModified }, { it.name == fileName }))
        }

        /** "FlareIns" -> "flareins-backup.zip", "FlareIns Debug" -> "flareins-debug-backup.zip". */
        fun fileNameFor(appName: String): String =
            appName.lowercase(java.util.Locale.ROOT).replace(' ', '-') + "-backup.zip" // i18n: file name suffix
        private const val TAG = "AutoBackup" // i18n: log tag
    }
}

/** [BackupDocuments] over the Storage Access Framework. */
class SafBackupDocuments(private val resolver: ContentResolver) : BackupDocuments {

    override suspend fun find(treeUri: String, name: String): String? {
        val entry = SafBackupWriter.bestMatch(name, list(treeUri)) ?: return null
        return documentUri(treeUri, entry.id)
    }

    override suspend fun list(treeUri: String): List<SafBackupWriter.Companion.Entry> {
        val tree = treeUri.toUri()
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
        )
        // Some providers (Seafile) first answer with a partial "still loading"
        // cursor; creating on that would add a duplicate, so wait for the real
        // listing even when a few entries are already visible.
        var last: List<SafBackupWriter.Companion.Entry> = emptyList()
        repeat(LOADING_RETRIES) {
            val cursor = resolver.query(children, projection, null, null, null) ?: return emptyList()
            cursor.use { c ->
                val loading = c.extras?.getBoolean(DocumentsContract.EXTRA_LOADING) == true
                last = buildList {
                    while (c.moveToNext()) {
                        val id = c.getString(0) ?: continue
                        val lastModified = if (c.isNull(2)) 0L else c.getLong(2)
                        add(SafBackupWriter.Companion.Entry(id, c.getString(1).orEmpty(), lastModified))
                    }
                }
                if (!loading) return last
            }
            delay(LOADING_WAIT_MS)
        }
        return last
    }

    override suspend fun documentUri(treeUri: String, id: String): String =
        DocumentsContract.buildDocumentUriUsingTree(treeUri.toUri(), id).toString()

    override suspend fun create(treeUri: String, name: String, mime: String): String? {
        val tree = treeUri.toUri()
        val parent = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val doc = DocumentsContract.createDocument(resolver, parent, mime, name) ?: return null
        Log.i(TAG, "created backup file $doc")
        return doc.toString()
    }

    override suspend fun open(docUri: String, mode: String): OutputStream =
        resolver.openOutputStream(docUri.toUri(), mode) ?: throw IOException("no output stream for $docUri")

    override suspend fun openInput(docUri: String): InputStream =
        resolver.openInputStream(docUri.toUri()) ?: throw IOException("no input stream for $docUri")

    override suspend fun read(docUri: String): ByteArray = openInput(docUri).use { it.readBytes() }

    override suspend fun remove(docUri: String): Boolean =
        runCatching { DocumentsContract.deleteDocument(resolver, docUri.toUri()) }.getOrDefault(false)

    private companion object {
        const val TAG = "AutoBackup" // i18n: log tag
        const val LOADING_RETRIES = 10
        const val LOADING_WAIT_MS = 500L
    }
}
