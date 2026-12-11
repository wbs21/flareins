package com.rrajath.grove.vault

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.zip.ZipInputStream

/** Bounded reader for the task/check-in/account entries of a backup zip. */
internal object BackupArchive {
    const val MAX_ENTRY_BYTES = 64L * 1024 * 1024
    const val MAX_TOTAL_BYTES = 512L * 1024 * 1024

    data class Entries(
        val tasks: List<Pair<String, ByteArray>>,
        val checkins: List<Pair<String, ByteArray>>,
        val account: List<Pair<String, ByteArray>>,
    )

    fun readEntries(input: InputStream): Entries {
        val tasks = mutableListOf<Pair<String, ByteArray>>()
        val checkins = mutableListOf<Pair<String, ByteArray>>()
        val account = mutableListOf<Pair<String, ByteArray>>()
        var totalBytes = 0L
        ZipInputStream(input).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (entry.isDirectory) continue
                val name = entry.name
                val prefix = when {
                    name.startsWith("tasks/") -> "tasks/"
                    name.startsWith("checkins/") -> "checkins/"
                    name.startsWith("account/") -> "account/"
                    else -> continue
                }
                val relative = name.removePrefix(prefix)
                if (relative.isBlank() || relative.split('/').any { it == ".." || it.isBlank() }) continue
                val bytes = zip.readLimited(MAX_ENTRY_BYTES)
                totalBytes += bytes.size
                if (totalBytes > MAX_TOTAL_BYTES) {
                    error("Backup is too large")
                }
                val target = when (prefix) {
                    "tasks/" -> tasks
                    "checkins/" -> checkins
                    else -> account
                }
                target += relative to bytes
            }
        }
        return Entries(tasks = tasks, checkins = checkins, account = account)
    }
}

/** Read one zip entry without ever exceeding [maxBytes] in memory. */
internal fun ZipInputStream.readLimited(maxBytes: Long): ByteArray {
    val out = ByteArrayOutputStream()
    val buffer = ByteArray(16 * 1024)
    var total = 0L
    while (true) {
        val read = read(buffer)
        if (read < 0) break
        total += read
        if (total > maxBytes) error("Backup entry is too large")
        out.write(buffer, 0, read)
    }
    return out.toByteArray()
}
