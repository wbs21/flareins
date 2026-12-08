package com.rrajath.grove.vault

import android.content.Context
import android.net.Uri
import com.flareins.engine.Engine
import com.rrajath.grove.checkin.CheckinOrg
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.InputStream
import java.text.SimpleDateFormat
import java.time.Instant
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * One manual backup: a zip containing `tasks/`, `notes/` and a small manifest.
 * It is deliberately a single file the user can save anywhere; restore is a
 * later feature.
 */
object VaultBackup {
    data class Result(
        val files: Int,
        val notes: Int,
        val tasks: Int,
        val checkins: Int = 0,
    )

    private const val PREFS = "flareins_backup"
    private const val KEY_LAST = "last_export_at"
    private const val KEY_CONFLICT_BATCH = "merge_conflict_batch"

    suspend fun export(
        context: Context,
        destination: Uri,
        tasks: FileStore?,
        notes: Engine,
        checkins: FileStore? = null,
    ): Result = withContext(Dispatchers.IO) {
        val output = context.contentResolver.openOutputStream(destination, "wt")
            ?: error("Cannot open backup destination")
        val result = try {
            writeZip(output, tasks, notes, checkins)
        } finally {
            runCatching { output.close() }
        }
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putLong(KEY_LAST, System.currentTimeMillis())
            .apply()
        result
    }

    /** Testable core: writes the zip to [output] without touching Android preferences. */
    suspend fun writeZip(
        output: java.io.OutputStream,
        tasks: FileStore?,
        notes: Engine,
        checkins: FileStore? = null,
    ): Result {
        var taskCount = 0
        var checkinCount = 0
        var noteCount = 0
        ZipOutputStream(BufferedOutputStream(output)).use { zip ->
            if (tasks != null) {
                for (entry in tasks.list()) {
                    if (entry.name.startsWith(".") || entry.name.contains("/.")) continue
                    val bytes = runCatching {
                        tasks.openInput(entry.name).use { it.readBytes() }
                    }.getOrElse {
                        tasks.read(entry.name).toByteArray(Charsets.UTF_8)
                    }
                    zip.putNextEntry(ZipEntry("tasks/${entry.name}"))
                    zip.write(bytes)
                    zip.closeEntry()
                    taskCount++
                }
            }
            if (checkins != null) {
                for (entry in checkins.list()) {
                    if (entry.name.startsWith(".") || entry.name.contains("/.")) continue
                    val bytes = readFile(checkins, entry.name)
                    zip.putNextEntry(ZipEntry("checkins/${entry.name}"))
                    zip.write(bytes)
                    zip.closeEntry()
                    checkinCount++
                }
            }
            for (entry in notes.vault.listFiles()) {
                val bytes = runCatching { notes.vault.readBytes(entry.path) }.getOrNull() ?: continue
                zip.putNextEntry(ZipEntry("notes/${entry.path}"))
                zip.write(bytes)
                zip.closeEntry()
                noteCount++
            }
            val manifest = JSONObject()
                .put("format", "flareins-vault-backup")
                .put("createdAt", Instant.now().toString())
                .put("tasks", taskCount)
                .put("checkins", checkinCount)
                .put("notes", noteCount)
            zip.putNextEntry(ZipEntry("backup-manifest.json"))
            zip.write(manifest.toString(2).toByteArray(Charsets.UTF_8))
            zip.closeEntry()
        }
        return Result(
            files = taskCount + checkinCount + noteCount,
            notes = noteCount,
            tasks = taskCount,
            checkins = checkinCount,
        )
    }

    suspend fun exportTasks(
        context: Context,
        destination: Uri,
        tasks: FileStore,
        checkins: FileStore? = null,
    ): Int = withContext(Dispatchers.IO) {
        val output = context.contentResolver.openOutputStream(destination, "wt")
            ?: error("Cannot open backup destination")
        val count = try {
            writeTasksZip(output, tasks, checkins)
        } finally {
            runCatching { output.close() }
        }
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putLong(KEY_LAST, System.currentTimeMillis())
            .apply()
        count
    }

    suspend fun writeTasksZip(
        output: java.io.OutputStream,
        tasks: FileStore,
        checkins: FileStore? = null,
    ): Int {
        var taskCount = 0
        var checkinCount = 0
        ZipOutputStream(BufferedOutputStream(output)).use { zip ->
            for (entry in tasks.list()) {
                if (entry.name.startsWith(".") || entry.name.contains("/.")) continue
                val bytes = readFile(tasks, entry.name)
                zip.putNextEntry(ZipEntry("tasks/${entry.name}"))
                zip.write(bytes)
                zip.closeEntry()
                taskCount++
            }
            if (checkins != null) {
                for (entry in checkins.list()) {
                    if (entry.name.startsWith(".") || entry.name.contains("/.")) continue
                    val bytes = readFile(checkins, entry.name)
                    zip.putNextEntry(ZipEntry("checkins/${entry.name}"))
                    zip.write(bytes)
                    zip.closeEntry()
                    checkinCount++
                }
            }
            val manifest = JSONObject()
                .put("format", "flareins-tasks-backup")
                .put("createdAt", Instant.now().toString())
                .put("tasks", taskCount)
                .put("checkins", checkinCount)
            zip.putNextEntry(ZipEntry("backup-manifest.json"))
            zip.write(manifest.toString(2).toByteArray(Charsets.UTF_8))
            zip.closeEntry()
        }
        return taskCount + checkinCount
    }

    /**
     * Merges `tasks/` and `checkins/` entries from a full or task-only backup.
     * Existing tasks not present in the backup stay; same-name tasks are
     * overwritten by the backup. Check-ins keep the larger count per day.
     * Notes are never touched. A safety copy of the current tasks and check-ins
     * is always written first.
     */
    suspend fun restoreTasks(
        context: Context,
        source: Uri,
        tasks: FileStore,
        checkins: FileStore? = null,
    ): RestoreResult = withContext(Dispatchers.IO) {
        val input = context.contentResolver.openInputStream(source)
            ?: error("Cannot open backup")
        val directory = File(context.filesDir, "flareins/backups").apply { mkdirs() }
        val safety = File(
            directory,
            // i18n: safety file name, not UI copy
            "tasks-checkins-before-restore-${SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())}.zip",
        ).also { file ->
            file.outputStream().use { writeTasksZip(it, tasks, checkins) }
        }
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val conflictRoot = File(context.filesDir, "flareins/merge-conflicts/$stamp")
        val result = input.use { restoreTasksZip(it, tasks, safety, conflictRoot, checkins) }
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (result.conflicts > 0 && conflictRoot.isDirectory) {
            prefs.edit().putString(KEY_CONFLICT_BATCH, conflictRoot.path).apply()
        } else {
            conflictRoot.deleteRecursively()
            prefs.edit().remove(KEY_CONFLICT_BATCH).apply()
        }
        result
    }

    /** Testable core used by [restoreTasks]. */
    suspend fun restoreTasksZip(
        input: InputStream,
        tasks: FileStore,
        safetyBackup: File? = null,
        conflictRoot: File? = null,
        checkins: FileStore? = null,
    ): RestoreResult {
        val entries = readBackupEntries(input)
        if (entries.tasks.isEmpty() && entries.checkins.isEmpty()) {
            error("Backup has no tasks/ or checkins/ files")
        }

        var restored = 0
        var conflicts = 0
        for ((relative, bytes) in entries.tasks) {
            if (conflictRoot != null && tasks.exists(relative)) {
                val current = readFile(tasks, relative)
                if (!current.contentEquals(bytes)) {
                    val conflict = File(conflictRoot, "tasks/$relative")
                    conflict.parentFile?.mkdirs()
                    conflict.writeBytes(current)
                    conflicts++
                }
            }
            writeFile(tasks, relative, bytes)
            restored++
        }
        tasks.dropRawSnapshots()
        var checkinsRestored = 0
        if (checkins != null) {
            for ((relative, bytes) in entries.checkins) {
                val backupText = bytes.toString(Charsets.UTF_8)
                val existing = runCatching {
                    checkins.read(relative)
                }.getOrNull().orEmpty()
                val merged = if (existing.isBlank()) {
                    backupText
                } else {
                    CheckinOrg.mergeMax(backupText, existing)
                }
                writeFile(checkins, relative, merged.toByteArray(Charsets.UTF_8))
                checkinsRestored++
            }
        }
        return RestoreResult(
            tasks = restored,
            checkins = checkinsRestored,
            safetyBackup = safetyBackup,
            conflicts = conflicts,
            conflictBatch = conflictRoot,
        )
    }

    data class RestoreResult(
        val tasks: Int,
        val checkins: Int = 0,
        val safetyBackup: File?,
        val conflicts: Int = 0,
        val conflictBatch: File? = null,
    )

    private data class BackupEntries(
        val tasks: List<Pair<String, ByteArray>>,
        val checkins: List<Pair<String, ByteArray>>,
    )

    private suspend fun readFile(store: FileStore, name: String): ByteArray =
        runCatching { store.openInput(name).use { it.readBytes() } }
            .getOrElse { store.read(name).toByteArray(Charsets.UTF_8) }

    private fun readBackupEntries(input: InputStream): BackupEntries {
        val tasks = mutableListOf<Pair<String, ByteArray>>()
        val checkins = mutableListOf<Pair<String, ByteArray>>()
        ZipInputStream(input).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (entry.isDirectory) continue
                val name = entry.name
                val prefix = when {
                    name.startsWith("tasks/") -> "tasks/"
                    name.startsWith("checkins/") -> "checkins/"
                    else -> continue
                }
                val relative = name.removePrefix(prefix)
                if (relative.isBlank() || relative.split('/').any { it == ".." || it.isBlank() }) continue
                val target = if (prefix == "tasks/") tasks else checkins
                target += relative to zip.readBytes()
            }
        }
        return BackupEntries(tasks = tasks, checkins = checkins)
    }

    private suspend fun writeFile(store: FileStore, relative: String, bytes: ByteArray) {
        runCatching {
            if (!store.exists(relative)) store.createBinary(relative)
            store.openOutput(relative).use { it.write(bytes) }
        }.getOrElse {
            if (!store.exists(relative)) store.create(relative)
            store.write(relative, bytes.toString(Charsets.UTF_8))
        }
    }

    data class NotesRestoreResult(
        val added: Int,
        val copied: Int,
        /** Existing files whose bytes already matched the backup. */
        val unchanged: Int,
        /** Entries rejected for an unsafe path or a write failure. */
        val skipped: Int,
        /** Up to 20 of the skipped entries, for a post-restore detail list. */
        val skippedPaths: List<String> = emptyList(),
        val safetyBackup: File? = null,
    )

    /**
     * Restores `notes/` entries from a full backup without deleting anything:
     * missing files are added, identical files are skipped, and a differing
     * existing file keeps its current content while the backup version is
     * written beside it as `name (restored ...).ext`.
     */
    suspend fun restoreNotes(context: Context, source: Uri, notes: Engine): NotesRestoreResult =
        withContext(Dispatchers.IO) {
            val input = context.contentResolver.openInputStream(source)
                ?: error("Cannot open backup")
            val directory = File(context.filesDir, "flareins/backups").apply { mkdirs() }
            val safety = File(
                directory,
                // i18n: safety file name, not UI copy
                "notes-before-restore-${SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())}.zip",
            ).also { file ->
                file.outputStream().use { writeNotesZip(it, notes) }
            }
            input.use { restoreNotesZip(it, notes) }.copy(safetyBackup = safety)
        }

    /** Testable notes-only zip writer, also used for the pre-restore safety copy. */
    suspend fun writeNotesZip(output: java.io.OutputStream, notes: Engine): Int {
        var count = 0
        ZipOutputStream(BufferedOutputStream(output)).use { zip ->
            for (entry in notes.vault.listFiles()) {
                val bytes = runCatching { notes.vault.readBytes(entry.path) }.getOrNull() ?: continue
                zip.putNextEntry(ZipEntry("notes/${entry.path}"))
                zip.write(bytes)
                zip.closeEntry()
                count++
            }
        }
        return count
    }

    /** Testable core of [restoreNotes]; note paths are validated before writing. */
    suspend fun restoreNotesZip(input: InputStream, notes: Engine): NotesRestoreResult {
        var added = 0
        var copied = 0
        var unchanged = 0
        var skipped = 0
        val skippedPaths = mutableListOf<String>()
        val stamp = SimpleDateFormat("yyyy-MM-dd HHmm", Locale.US).format(Date())
        ZipInputStream(input).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (entry.isDirectory) continue
                if (!entry.name.startsWith("notes/")) continue
                val relative = entry.name.removePrefix("notes/")
                if (!isSafeRestorePath(relative)) {
                    skipped++
                    if (skippedPaths.size < 20) skippedPaths += relative
                    continue
                }
                val bytes = zip.readBytes()
                runCatching {
                    when {
                        !notes.vault.exists(relative) -> {
                            writeRestoredFile(notes, relative, bytes)
                            added++
                        }
                        notes.vault.readBytes(relative).contentEquals(bytes) -> unchanged++
                        else -> {
                            writeRestoredFile(notes, restoredCopyPath(notes, relative, stamp), bytes)
                            copied++
                        }
                    }
                }.onFailure {
                    skipped++
                    if (skippedPaths.size < 20) skippedPaths += relative
                }
            }
        }
        notes.reconcile()
        return NotesRestoreResult(added, copied, unchanged, skipped, skippedPaths)
    }

    private fun isSafeRestorePath(path: String): Boolean {
        if (path.isBlank() || path.startsWith("/") || path.contains('\\') || path.contains(':')) {
            return false
        }
        return path.split('/').none { it.isEmpty() || it == "." || it == ".." }
    }

    private fun writeRestoredFile(notes: Engine, path: String, bytes: ByteArray) {
        if (path.endsWith(".md", ignoreCase = true)) {
            notes.createNote(path, bytes.toString(Charsets.UTF_8))
        } else {
            notes.vault.writeBytes(ByteArrayInputStream(bytes), path)
        }
    }

    private fun restoredCopyPath(notes: Engine, path: String, stamp: String): String {
        val slash = path.lastIndexOf('/')
        val directory = if (slash >= 0) path.substring(0, slash + 1) else ""
        val name = path.substringAfterLast('/')
        val dot = name.lastIndexOf('.')
        val stem = if (dot > 0) name.substring(0, dot) else name
        val extension = if (dot > 0) name.substring(dot) else ""
        var candidate = "$directory$stem (restored $stamp)$extension"
        var suffix = 2
        while (notes.vault.exists(candidate)) {
            candidate = "$directory$stem (restored $stamp $suffix)$extension"
            suffix++
        }
        return candidate
    }

    /** Restores the pre-merge versions preserved by the last merge. */
    suspend fun restoreConflicts(context: Context, tasks: FileStore): Int =
        withContext(Dispatchers.IO) {
            val batch = lastConflictBatch(context) ?: return@withContext 0
            val batchTasks = File(batch, "tasks")
            var restored = 0
            batchTasks.walkTopDown().filter { it.isFile }.forEach { file ->
                val relative = file.relativeTo(batchTasks).invariantSeparatorsPath
                writeFile(tasks, relative, file.readBytes())
                restored++
            }
            tasks.dropRawSnapshots()
            batch.deleteRecursively()
            context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().remove(KEY_CONFLICT_BATCH).apply()
            restored
        }

    fun discardConflicts(context: Context) {
        lastConflictBatch(context)?.deleteRecursively()
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().remove(KEY_CONFLICT_BATCH).apply()
    }

    fun lastConflictBatch(context: Context): File? {
        val path = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_CONFLICT_BATCH, null) ?: return null
        val file = File(path)
        return file.takeIf { it.isDirectory && File(it, "tasks").walkTopDown().any { f -> f.isFile } }
    }

    fun conflictCount(batch: File?): Int =
        batch?.let { File(it, "tasks").walkTopDown().count { f -> f.isFile } } ?: 0

    fun lastExportAt(context: Context): Long =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getLong(KEY_LAST, 0L)
}
