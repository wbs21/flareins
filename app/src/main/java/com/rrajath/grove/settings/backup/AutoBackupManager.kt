package com.rrajath.grove.settings.backup

import com.rrajath.grove.coremodel.AppDispatchers
import com.rrajath.grove.coremodel.settings.SettingsSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.security.MessageDigest

/**
 * Writes timestamped full backups into the user's chosen folder on a user-set
 * cadence measured in days/weeks: tasks, check-ins, accounting and notes. Older
 * versions are pruned to the user's retention limit.
 *
 * This is a backup, not editor auto-save: a change does not trigger a write.
 * [start] checks once at process start and then hourly while the app is alive;
 * [backupIfDue] is also called when the app returns to the foreground. Incremental
 * writes are skipped when the file-content signature is unchanged; a successful
 * no-op check still advances the incremental interval. Full zips are written on
 * their own schedule even when the content is unchanged.
 */
class AutoBackupManager(
    private val scope: CoroutineScope,
    private val settings: SettingsSource,
    private val content: AutoBackupContent,
    private val writer: BackupWriter,
    private val status: AutoBackupStatusSink,
    private val dispatchers: AppDispatchers,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    /** What would be written, where, and the stable content signature. */
    private data class Snapshot(val treeUri: String, val signature: String)

    /** Serializes writes so a due check and a manual flush never interleave. */
    private val writeMutex = Mutex()

    fun start(): Job = scope.launch {
        repairIfMissing()
        while (isActive) {
            backupIfDue()
            delay(CHECK_INTERVAL_MS)
        }
    }

    /**
     * Write now only when the configured interval has elapsed since the last
     * successful check. No-op while disabled or without a folder.
     */
    suspend fun backupIfDue() {
        val s = settings.current()
        if (!s.autoBackupEnabled) return
        val now = clock()
        val incrementalDue = s.autoBackupLastSuccessAt?.let {
            now - it >= s.autoBackupIntervalDays.coerceAtLeast(1) * DAY_MS
        } ?: true
        val fullDue = s.autoBackupLastFullAt?.let {
            now - it >= s.autoBackupFullIntervalDays.coerceAtLeast(1) * DAY_MS
        } ?: true
        if (!incrementalDue && !fullDue) return
        writeIfChanged(force = false)
    }

    /**
     * Write the current state now if it differs from the last write ([force]:
     * regardless, e.g. replacing a file another device wrote). Used by the
     * Settings action after enabling or changing the folder.
     */
    suspend fun flush(force: Boolean = false) {
        writeIfChanged(force)
    }

    /**
     * The last write is on record but the file is gone (deleted in a file manager):
     * write it again. The hash skip would otherwise hold off until the next interval.
     */
    suspend fun repairIfMissing() {
        val s = settings.current()
        val treeUri = s.autoBackupTreeUri?.takeIf { s.autoBackupEnabled && s.autoBackupLastHash != null } ?: return
        val exists = withContext(dispatchers.io) { runCatching { writer.exists(treeUri) }.getOrDefault(true) }
        if (!exists) writeIfChanged(force = true)
    }

    private suspend fun currentSnapshot(): Snapshot? {
        val s = settings.current()
        val treeUri = s.autoBackupTreeUri?.takeIf { s.autoBackupEnabled } ?: return null
        val signature = content.signature() ?: return null
        return Snapshot(treeUri, signature)
    }

    private suspend fun writeIfChanged(force: Boolean) = writeMutex.withLock {
        val snapshot = currentSnapshot() ?: return@withLock
        val current = settings.current()
        if (!current.autoBackupEnabled || current.autoBackupTreeUri != snapshot.treeUri) return@withLock
        val signature = snapshot.signature
        val now = clock()
        val lastFullAt = current.autoBackupLastFullAt
        val fullDue = lastFullAt == null ||
            now - lastFullAt >= current.autoBackupFullIntervalDays * DAY_MS
        if (fullDue) {
            val result = withContext(dispatchers.io) {
                runCatching {
                    writer.writeVersionedStreamed(snapshot.treeUri, now) { output ->
                        content.writeTo(output)
                    }.getOrThrow()
                    runCatching { writer.pruneFull(snapshot.treeUri, current.autoBackupFullRetentionCount) }
                }
            }
            if (result.isSuccess) status.recordAutoBackupFullSuccess(snapshot.treeUri, now, signature)
            else status.recordAutoBackupFailure(snapshot.treeUri, result.exceptionOrNull()?.message)
            return@withLock
        }
        if (!force && signature == current.autoBackupLastHash) {
            // A successful no-op check still starts the next interval.
            status.recordAutoBackupSuccess(snapshot.treeUri, now, signature)
            return@withLock
        }
        val result = withContext(dispatchers.io) {
            runCatching {
                val streamed = writer.writeIncrementalStreamed(snapshot.treeUri, now) { visit ->
                    content.streamEntries(visit)
                }
                if (streamed != null) {
                    streamed.getOrThrow()
                } else {
                    val file = content.encode() ?: throw IllegalStateException("backup content unavailable")
                    writer.writeIncremental(snapshot.treeUri, file.bytes, now).getOrThrow()
                }
                runCatching { writer.pruneIncremental(snapshot.treeUri, current.autoBackupRetentionCount) }
            }
        }
        if (result.isSuccess) status.recordAutoBackupSuccess(snapshot.treeUri, now, signature)
        else status.recordAutoBackupFailure(snapshot.treeUri, result.exceptionOrNull()?.message)
    }

    companion object {
        private const val DAY_MS = 24L * 60L * 60L * 1000L
        /** How often the app re-checks whether the interval elapsed. */
        private const val CHECK_INTERVAL_MS = 60L * 60L * 1000L

        fun sha256(bytes: ByteArray): String =
            MessageDigest.getInstance("SHA-256").digest(bytes)
                .joinToString("") { "%02x".format(it) }
    }
}
