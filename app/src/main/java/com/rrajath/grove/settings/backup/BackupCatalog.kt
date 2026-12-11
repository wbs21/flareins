package com.rrajath.grove.settings.backup

import java.io.File
import java.util.zip.ZipFile

/** A validated restore point plus the temporary zip used by the existing merge code. */
data class RestorePlan(
    val point: BackupPoint,
    val archive: File,
    val tasks: Int,
    val checkins: Int,
    val account: Int,
    val notes: Int,
    val complete: Boolean,
)

/**
 * The read side of automatic backups: lists restore points and prepares one
 * into a checked temporary zip before any vault data is touched.
 */
class BackupCatalog(private val writer: BackupWriter) {

    suspend fun points(treeUri: String): List<BackupPoint> =
        writer.points(treeUri).sortedWith(
            compareByDescending<BackupPoint> { it.createdAt }.thenByDescending { it.name },
        )

    suspend fun health(
        treeUri: String,
        points: List<BackupPoint>,
    ): Map<String, BackupPointHealth> = writer.health(treeUri, points)

    suspend fun prepare(treeUri: String, point: BackupPoint, directory: File): RestorePlan {
        directory.mkdirs()
        val archive = File(directory, "restore-${System.currentTimeMillis()}-${System.nanoTime()}.zip")
        val copied = archive.outputStream().use { output ->
            writer.copyPointTo(treeUri, point, output)
        }
        if (!copied) {
            archive.delete()
            return RestorePlan(point, archive, 0, 0, 0, 0, complete = false)
        }
        return try {
            ZipFile(archive).use { zip ->
                var tasks = 0
                var checkins = 0
                var account = 0
                var notes = 0
                zip.entries().asSequence().forEach { entry ->
                    if (entry.isDirectory) return@forEach
                    when {
                        entry.name.startsWith("tasks/") -> tasks++
                        entry.name.startsWith("checkins/") -> checkins++
                        entry.name.startsWith("account/") -> account++
                        entry.name.startsWith("notes/") -> notes++
                    }
                }
                val complete = tasks + checkins + account + notes > 0
                if (!complete) archive.delete()
                RestorePlan(
                    point = point,
                    archive = archive,
                    tasks = tasks,
                    checkins = checkins,
                    account = account,
                    notes = notes,
                    complete = complete,
                )
            }
        } catch (e: Exception) {
            archive.delete()
            RestorePlan(point, archive, 0, 0, 0, 0, complete = false)
        }
    }
}
