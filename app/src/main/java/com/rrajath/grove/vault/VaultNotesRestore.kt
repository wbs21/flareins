package com.rrajath.grove.vault

import android.content.Context
import android.net.Uri
import com.flareins.engine.Engine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedOutputStream
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Notes-only zip writing and non-destructive restore. Existing notes are never
 * overwritten: a different backup version is written beside the current file
 * as `name (restored ...).ext`.
 */
internal object VaultNotesRestore {

    suspend fun restore(
        context: Context,
        source: Uri,
        notes: Engine,
        notesDir: String,
    ): VaultBackup.NotesRestoreResult = withContext(Dispatchers.IO) {
        val input = context.contentResolver.openInputStream(source)
            ?: error("Cannot open backup")
        val directory = File(context.filesDir, "flareins/backups").apply { mkdirs() }
        val safety = File(
            directory,
            // i18n: safety file name, not UI copy
            "notes-before-restore-${SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())}.zip",
        ).also { file ->
            file.outputStream().use { writeZip(it, notes, notesDir) }
        }
        pruneSafetyBackups(directory, "notes-before-restore-")
        input.use { restoreZip(it, notes, notesDir) }.copy(safetyBackup = safety)
    }

    /** Testable notes-only zip writer, also used for the pre-restore safety copy. */
    suspend fun writeZip(output: OutputStream, notes: Engine, notesDir: String): Int {
        var count = 0
        val notesPrefix = directoryPrefix(notesDir)
        ZipOutputStream(BufferedOutputStream(output)).use { zip ->
            for (entry in notes.vault.listFiles()) {
                val relative = entry.path.removePrefix(notesPrefix)
                if (notesPrefix.isNotEmpty() && relative == entry.path) continue
                val bytes = notes.vault.readBytes(entry.path)
                zip.putNextEntry(ZipEntry("notes/$relative"))
                zip.write(bytes)
                zip.closeEntry()
                count++
            }
        }
        return count
    }

    /** Testable core of [restore]; note paths are validated before writing. */
    suspend fun restoreZip(
        input: InputStream,
        notes: Engine,
        notesDir: String,
    ): VaultBackup.NotesRestoreResult {
        var added = 0
        var copied = 0
        var unchanged = 0
        var skipped = 0
        val skippedPaths = mutableListOf<String>()
        val stamp = SimpleDateFormat("yyyy-MM-dd HHmm", Locale.US).format(Date())
        val notesPrefix = directoryPrefix(notesDir)
        ZipInputStream(input).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (entry.isDirectory) continue
                if (!entry.name.startsWith("notes/")) continue
                val backupPath = entry.name.removePrefix("notes/")
                if (!isSafeRestorePath(backupPath)) {
                    skipped++
                    if (skippedPaths.size < 20) skippedPaths += backupPath
                    continue
                }
                val relative = notesPrefix + backupPath
                val bytes = runCatching { zip.readLimited(BackupArchive.MAX_ENTRY_BYTES) }
                    .getOrElse {
                        skipped++
                        if (skippedPaths.size < 20) skippedPaths += backupPath
                        continue
                    }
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
                    if (skippedPaths.size < 20) skippedPaths += backupPath
                }
            }
        }
        notes.reconcile()
        return VaultBackup.NotesRestoreResult(added, copied, unchanged, skipped, skippedPaths)
    }

    /** `""` for the vault root, otherwise a trailing slash so `removePrefix` is segment-safe. */
    private fun directoryPrefix(directory: String): String =
        directory.trim('/').let { if (it.isEmpty()) "" else "$it/" }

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

    /** Keep the newest few pre-restore safety copies; older ones are only disk clutter. */
    private fun pruneSafetyBackups(directory: File, prefix: String, keep: Int = 5) {
        directory.listFiles()
            ?.filter { it.isFile && it.name.startsWith(prefix) }
            ?.sortedByDescending { it.name }
            ?.drop(keep)
            ?.forEach { runCatching { it.delete() } }
    }
}
