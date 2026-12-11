package com.rrajath.grove.vault

import android.content.Context
import android.net.Uri
import androidx.core.content.edit
import com.flareins.engine.Engine
import com.flareins.record.AccountOrg
import com.flareins.record.CheckinOrg
import com.rrajath.grove.coreorg.org.TaskRecordMerge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.InputStream
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.time.Instant
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import com.rrajath.grove.coreorg.vault.FileStore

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
        val account: Int = 0,
        /** Stable hash of the backed-up paths and bytes; excludes the manifest timestamp. */
        val contentHash: String = "",
    )

    suspend fun export(
        context: Context,
        destination: Uri,
        tasks: FileStore?,
        notes: Engine,
        checkins: FileStore? = null,
        account: FileStore? = null,
        notesDir: String = "",
    ): Result = withContext(Dispatchers.IO) {
        val output = context.contentResolver.openOutputStream(destination, "wt")
            ?: error("Cannot open backup destination")
        val result = try {
            writeZip(output, tasks, notes, checkins, account, notesDir)
        } finally {
            runCatching { output.close() }
        }
        VaultBackupPrefs.markExport(context)
        result
    }

    /** Testable core: writes the zip to [output] without touching Android preferences. */
    suspend fun writeZip(
        output: java.io.OutputStream,
        tasks: FileStore?,
        notes: Engine,
        checkins: FileStore? = null,
        account: FileStore? = null,
        notesDir: String = "",
    ): Result {
        val digest = MessageDigest.getInstance("SHA-256")
        var taskCount = 0
        var checkinCount = 0
        var accountCount = 0
        var noteCount = 0
        ZipOutputStream(BufferedOutputStream(output)).use { zip ->
            forEachContentEntry(tasks, notes, checkins, account, notesDir) { name, bytes ->
                includeInDigest(digest, name, bytes)
                when {
                    name.startsWith("tasks/") -> taskCount++
                    name.startsWith("checkins/") -> checkinCount++
                    name.startsWith("account/") -> accountCount++
                    name.startsWith("notes/") -> noteCount++
                }
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
            val manifest = JSONObject()
                .put("schema", 1)
                .put("format", "flareins-vault-backup")
                .put("createdAt", Instant.now().toString())
                .put("tasks", taskCount)
                .put("checkins", checkinCount)
                .put("account", accountCount)
                .put("notes", noteCount)
            zip.putNextEntry(ZipEntry("backup-manifest.json"))
            zip.write(manifest.toString(2).toByteArray(Charsets.UTF_8))
            zip.closeEntry()
        }
        return Result(
            files = taskCount + checkinCount + accountCount + noteCount,
            notes = noteCount,
            tasks = taskCount,
            checkins = checkinCount,
            account = accountCount,
            contentHash = digest.digest().joinToString("") { "%02x".format(it) },
        )
    }

    /** The same stable content hash as [writeZip], without building a zip in memory. */
    suspend fun contentHash(
        tasks: FileStore?,
        notes: Engine,
        checkins: FileStore? = null,
        account: FileStore? = null,
        notesDir: String = "",
    ): String {
        val digest = MessageDigest.getInstance("SHA-256")
        forEachContentEntry(tasks, notes, checkins, account, notesDir) { name, bytes ->
            includeInDigest(digest, name, bytes)
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /** Walk the backed-up content once, in the same order as [writeZip]. */
    suspend fun forEachContentEntry(
        tasks: FileStore?,
        notes: Engine,
        checkins: FileStore?,
        account: FileStore?,
        notesDir: String,
        visit: suspend (String, ByteArray) -> Unit,
    ) {
        val notesPrefix = directoryPrefix(notesDir)
        if (tasks != null) {
            for (entry in tasks.list()) {
                if (entry.name.startsWith(".") || entry.name.contains("/.")) continue
                val bytes = runCatching {
                    tasks.openInput(entry.name).use { it.readBytes() }
                }.getOrElse {
                    tasks.read(entry.name).toByteArray(Charsets.UTF_8)
                }
                visit("tasks/${entry.name}", bytes)
            }
        }
        if (checkins != null) {
            for (entry in checkins.list()) {
                if (!entry.name.endsWith(".org", ignoreCase = true)) continue
                visit("checkins/${entry.name}", readFile(checkins, entry.name))
            }
        }
        if (account != null) {
            for (entry in account.list()) {
                if (entry.name != AccountOrg.FILE_NAME) continue
                visit("account/${entry.name}", readFile(account, entry.name))
            }
        }
        for (entry in notes.vault.listFiles()) {
            val relative = entry.path.removePrefix(notesPrefix)
            if (notesPrefix.isNotEmpty() && relative == entry.path) continue
            visit("notes/$relative", notes.vault.readBytes(entry.path))
        }
    }

    /** `""` for the vault root, otherwise a trailing slash so `removePrefix` is segment-safe. */
    private fun directoryPrefix(directory: String): String =
        directory.trim('/').let { if (it.isEmpty()) "" else "$it/" }

    private fun includeInDigest(digest: MessageDigest, name: String, bytes: ByteArray) {
        digest.update(name.toByteArray(Charsets.UTF_8))
        digest.update(0)
        digest.update(ByteBuffer.allocate(4).putInt(bytes.size).array())
        digest.update(bytes)
    }

    suspend fun exportTasks(
        context: Context,
        destination: Uri,
        tasks: FileStore,
        checkins: FileStore? = null,
        account: FileStore? = null,
    ): Int = withContext(Dispatchers.IO) {
        val output = context.contentResolver.openOutputStream(destination, "wt")
            ?: error("Cannot open backup destination")
        val count = try {
            writeTasksZip(output, tasks, checkins, account)
        } finally {
            runCatching { output.close() }
        }
        VaultBackupPrefs.markExport(context)
        count
    }

    suspend fun writeTasksZip(
        output: java.io.OutputStream,
        tasks: FileStore,
        checkins: FileStore? = null,
        account: FileStore? = null,
    ): Int {
        var taskCount = 0
        var checkinCount = 0
        var accountCount = 0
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
                    if (!entry.name.endsWith(".org", ignoreCase = true)) continue
                    val bytes = readFile(checkins, entry.name)
                    zip.putNextEntry(ZipEntry("checkins/${entry.name}"))
                    zip.write(bytes)
                    zip.closeEntry()
                    checkinCount++
                }
            }
            if (account != null) {
                for (entry in account.list()) {
                    if (entry.name != AccountOrg.FILE_NAME) continue
                    val bytes = readFile(account, entry.name)
                    zip.putNextEntry(ZipEntry("account/${entry.name}"))
                    zip.write(bytes)
                    zip.closeEntry()
                    accountCount++
                }
            }
            val manifest = JSONObject()
                .put("schema", 1)
                .put("format", "flareins-tasks-backup")
                .put("createdAt", Instant.now().toString())
                .put("tasks", taskCount)
                .put("checkins", checkinCount)
                .put("account", accountCount)
            zip.putNextEntry(ZipEntry("backup-manifest.json"))
            zip.write(manifest.toString(2).toByteArray(Charsets.UTF_8))
            zip.closeEntry()
        }
        return taskCount + checkinCount + accountCount
    }

    /**
     * Merges `tasks/`, `checkins/` and `account/` entries from a full or
     * task-only backup. Task files merge record by record: a matching top-level
     * heading keeps the version whose latest date is later, and records present
     * on only one side stay. Check-in projects keep the whole project file with
     * more check-ins; accounting merges into its single file with the current
     * record winning, backup-only records added, and duplicates removed. Notes
     * are never touched. A safety copy of the current tasks,
     * check-ins and account book is always written first.
     */
    suspend fun restoreTasks(
        context: Context,
        source: Uri,
        tasks: FileStore,
        checkins: FileStore? = null,
        account: FileStore? = null,
    ): RestoreResult = withContext(Dispatchers.IO) {
        val input = context.contentResolver.openInputStream(source)
            ?: error("Cannot open backup")
        val directory = File(context.filesDir, "flareins/backups").apply { mkdirs() }
        val safety = File(
            directory,
            // i18n: safety file name, not UI copy
            "tasks-checkins-account-before-restore-${SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())}.zip",
        ).also { file ->
            file.outputStream().use { writeTasksZip(it, tasks, checkins, account) }
        }
        pruneSafetyBackups(directory, "tasks-checkins-account-before-restore-")
        input.use { restoreTasksZip(it, tasks, safety, checkins, account) }
    }

    /** Testable core used by [restoreTasks]. */
    suspend fun restoreTasksZip(
        input: InputStream,
        tasks: FileStore,
        safetyBackup: File? = null,
        checkins: FileStore? = null,
        account: FileStore? = null,
    ): RestoreResult {
        val entries = BackupArchive.readEntries(input)
        if (entries.tasks.isEmpty() && entries.checkins.isEmpty() && entries.account.isEmpty()) {
            error("Backup has no tasks/, checkins/ or account/ files")
        }
        if (entries.checkins.isNotEmpty() && checkins == null) {
            error("Check-in library is not ready")
        }
        if (entries.account.isNotEmpty() && account == null) {
            error("Account library is not ready")
        }

        var restored = 0
        for ((relative, backupBytes) in entries.tasks) {
            val existing = if (relative.endsWith(".org", ignoreCase = true) && tasks.exists(relative)) {
                readFile(tasks, relative).toString(Charsets.UTF_8)
            } else {
                null
            }
            val mergedBytes = if (existing != null) {
                TaskRecordMerge.merge(existing, backupBytes.toString(Charsets.UTF_8))
                    .text
                    .toByteArray(Charsets.UTF_8)
            } else {
                backupBytes
            }
            writeFile(tasks, relative, mergedBytes)
            restored++
        }
        tasks.dropRawSnapshots()
        var checkinsRestored = 0
        if (checkins != null) {
            for ((relative, bytes) in entries.checkins) {
                if (!relative.endsWith(".org", ignoreCase = true)) continue
                val backupText = bytes.toString(Charsets.UTF_8)
                val existing = runCatching {
                    checkins.read(relative)
                }.getOrNull().orEmpty()
                val merged = if (existing.isBlank()) {
                    backupText
                } else {
                    CheckinOrg.mergeByTotal(backupText, existing, relative)
                }
                writeFile(checkins, relative, merged.toByteArray(Charsets.UTF_8))
                checkinsRestored++
            }
        }
        var accountRecords = 0
        if (account != null) {
            for ((relative, bytes) in entries.account) {
                if (relative != AccountOrg.FILE_NAME) continue
                val backupText = bytes.toString(Charsets.UTF_8)
                val existing = runCatching {
                    account.read(relative)
                }.getOrNull().orEmpty()
                val merged = if (existing.isBlank()) {
                    AccountOrg.parse(backupText)
                } else {
                    AccountOrg.merge(backupText, existing)
                }
                writeFile(account, relative, AccountOrg.render(merged).toByteArray(Charsets.UTF_8))
                accountRecords += merged.size
            }
        }
        return RestoreResult(
            tasks = restored,
            checkins = checkinsRestored,
            account = accountRecords,
            safetyBackup = safetyBackup,
        )
    }

    data class RestoreResult(
        val tasks: Int,
        val checkins: Int = 0,
        val account: Int = 0,
        val safetyBackup: File?,
        /** Kept for old merge batches created before record-level task merging. */
        val conflicts: Int = 0,
        val conflictBatch: File? = null,
    )

    private suspend fun readFile(store: FileStore, name: String): ByteArray =
        runCatching { store.openInput(name).use { it.readBytes() } }
            .getOrElse { store.read(name).toByteArray(Charsets.UTF_8) }

    /** Keep the newest few pre-restore safety copies; older ones are only disk clutter. */
    private fun pruneSafetyBackups(directory: File, prefix: String, keep: Int = 5) {
        directory.listFiles()
            ?.filter { it.isFile && it.name.startsWith(prefix) }
            ?.sortedByDescending { it.name }
            ?.drop(keep)
            ?.forEach { runCatching { it.delete() } }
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
    suspend fun restoreNotes(
        context: Context,
        source: Uri,
        notes: Engine,
        notesDir: String = "",
    ): NotesRestoreResult = VaultNotesRestore.restore(context, source, notes, notesDir)

    /** Testable notes-only zip writer, also used for the pre-restore safety copy. */
    suspend fun writeNotesZip(output: java.io.OutputStream, notes: Engine, notesDir: String = ""): Int =
        VaultNotesRestore.writeZip(output, notes, notesDir)

    /** Testable core of [restoreNotes]; note paths are validated before writing. */
    suspend fun restoreNotesZip(
        input: InputStream,
        notes: Engine,
        notesDir: String = "",
    ): NotesRestoreResult = VaultNotesRestore.restoreZip(input, notes, notesDir)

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
            VaultBackupPrefs.clearConflictBatch(context)
            restored
        }

    fun discardConflicts(context: Context) {
        lastConflictBatch(context)?.deleteRecursively()
        VaultBackupPrefs.clearConflictBatch(context)
    }

    fun lastConflictBatch(context: Context): File? = VaultBackupPrefs.lastConflictBatch(context)

    fun conflictCount(batch: File?): Int = VaultBackupPrefs.conflictCount(batch)

    fun lastExportAt(context: Context): Long = VaultBackupPrefs.lastExportAt(context)
}
