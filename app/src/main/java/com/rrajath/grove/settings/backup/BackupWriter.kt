package com.rrajath.grove.settings.backup

import java.io.OutputStream

typealias BackupEntryVisitor = suspend (String, ByteArray) -> Unit

enum class BackupPointKind { FULL, INCREMENTAL }

/** Whether a listed restore point can still be materialized. */
enum class BackupPointHealth { AVAILABLE, MISSING, UNKNOWN }

/** One selectable automatic-backup restore point. */
data class BackupPoint(
    val id: String,
    val name: String,
    val kind: BackupPointKind,
    val createdAt: Long,
)

/** Writes automatic backup files into a chosen folder. [SafBackupWriter] in the app, a fake in tests. */
interface BackupWriter {
    /** Replace the single legacy backup file in [treeUri] with [bytes]; kept for compatibility. */
    suspend fun write(treeUri: String, bytes: ByteArray): Result<Unit>

    /** Write one timestamped full zip. */
    suspend fun writeVersioned(treeUri: String, bytes: ByteArray, at: Long): Result<Unit> =
        write(treeUri, bytes)

    /** Write one timestamped full zip directly into the destination stream. */
    suspend fun writeVersionedStreamed(
        treeUri: String,
        at: Long,
        write: suspend (OutputStream) -> Boolean,
    ): Result<Unit> {
        val output = java.io.ByteArrayOutputStream()
        if (!write(output)) return Result.failure(IllegalStateException("backup content unavailable"))
        return writeVersioned(treeUri, output.toByteArray(), at)
    }

    /** Write a content-addressed incremental manifest and only the new objects. */
    suspend fun writeIncremental(treeUri: String, zipBytes: ByteArray, at: Long): Result<Unit> =
        Result.failure(UnsupportedOperationException("incremental backup unavailable"))

    /**
     * Write an incremental manifest directly from entries, without a zip.
     * Null means the writer only supports [writeIncremental] and the caller
     * should fall back to buffering.
     */
    suspend fun writeIncrementalStreamed(
        treeUri: String,
        at: Long,
        entries: suspend (BackupEntryVisitor) -> Boolean,
    ): Result<Unit>? = null

    /** Remove older incremental manifests and unreferenced objects. */
    suspend fun pruneIncremental(treeUri: String, keep: Int): Int = 0

    /** Remove older full zip backups. */
    suspend fun pruneFull(treeUri: String, keep: Int): Int = 0

    /** Full zips and incremental manifests in [treeUri], newest first. */
    suspend fun points(treeUri: String): List<BackupPoint> = emptyList()

    /** Lightweight availability check for the restore-point list. */
    suspend fun health(treeUri: String, points: List<BackupPoint>): Map<String, BackupPointHealth> =
        points.associate { it.id to BackupPointHealth.UNKNOWN }

    /** Materialize [point] as a zip that existing restore code can read. */
    suspend fun readPoint(treeUri: String, point: BackupPoint): ByteArray? = null

    /** Stream [point] into [output] without buffering the whole backup in memory. */
    suspend fun copyPointTo(treeUri: String, point: BackupPoint, output: OutputStream): Boolean {
        val bytes = readPoint(treeUri, point) ?: return false
        output.write(bytes)
        return true
    }

    /** Whether at least one backup file is in [treeUri]. Throws when the folder can't be read. */
    suspend fun exists(treeUri: String): Boolean
}

/** Where [AutoBackupManager] records each write's outcome. [com.rrajath.grove.settings.SettingsRepository] in the app. */
interface AutoBackupStatusSink {
    /** Each applies only while [treeUri] is still the backup folder: a late write never paints a newer folder's status. */
    suspend fun recordAutoBackupSuccess(treeUri: String, at: Long, hash: String)
    suspend fun recordAutoBackupFullSuccess(treeUri: String, at: Long, hash: String)
    suspend fun recordAutoBackupFailure(treeUri: String, message: String? = null)
}
