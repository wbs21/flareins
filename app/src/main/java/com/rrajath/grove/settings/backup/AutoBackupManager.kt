package com.rrajath.grove.settings.backup

import com.rrajath.grove.coremodel.AppDispatchers
import com.rrajath.grove.coredata.data.FavoriteNote
import com.rrajath.grove.search.SavedSearch
import com.rrajath.grove.coremodel.settings.GroveSettings
import com.rrajath.grove.settings.SettingsSerialization
import com.rrajath.grove.coremodel.settings.SettingsSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.security.MessageDigest

/**
 * Keeps `<app name>-settings.json` in the user's chosen folder on a user-set
 * cadence measured in days/weeks.
 *
 * This is a backup, not editor auto-save: a change to settings does not trigger
 * a write. [start] checks once at process start and then hourly while the app is
 * alive; [backupIfDue] is also called when the app returns to the foreground.
 * A write is skipped when the serialized content is unchanged, and a successful
 * no-op check still advances [GroveSettings.autoBackupLastSuccessAt] so the next
 * interval is measured from it.
 */
class AutoBackupManager(
    private val scope: CoroutineScope,
    private val settings: SettingsSource,
    private val favorites: Flow<List<FavoriteNote>>,
    private val savedSearches: Flow<List<SavedSearch>>,
    private val writer: BackupWriter,
    private val status: AutoBackupStatusSink,
    private val dispatchers: AppDispatchers,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    /** What would be written, and where. */
    private data class Snapshot(val treeUri: String, val text: String)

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
        val intervalMs = s.autoBackupIntervalDays.coerceAtLeast(1) * DAY_MS
        val last = s.autoBackupLastSuccessAt
        if (last != null && clock() - last < intervalMs) return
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

    private suspend fun currentSnapshot(): Snapshot? = withContext(dispatchers.default) {
        snapshotOf(settings.current(), favorites.first(), savedSearches.first())
    }

    private fun snapshotOf(
        s: GroveSettings,
        favorites: List<FavoriteNote>,
        searches: List<SavedSearch>,
    ): Snapshot? {
        val treeUri = s.autoBackupTreeUri?.takeIf { s.autoBackupEnabled } ?: return null
        return Snapshot(treeUri, SettingsSerialization.export(s, favorites, searches))
    }

    private suspend fun writeIfChanged(force: Boolean) = writeMutex.withLock {
        val snapshot = currentSnapshot() ?: return@withLock
        val current = settings.current()
        if (!current.autoBackupEnabled || current.autoBackupTreeUri != snapshot.treeUri) return@withLock
        val hash = sha256(snapshot.text)
        if (!force && hash == current.autoBackupLastHash) {
            // A successful no-op check still starts the next interval.
            status.recordAutoBackupSuccess(snapshot.treeUri, clock(), hash)
            return@withLock
        }
        val result = withContext(dispatchers.io) {
            runCatching { writer.write(snapshot.treeUri, snapshot.text).getOrThrow() }
        }
        if (result.isSuccess) status.recordAutoBackupSuccess(snapshot.treeUri, clock(), hash)
        else status.recordAutoBackupFailure(snapshot.treeUri)
    }

    companion object {
        private const val DAY_MS = 24L * 60L * 60L * 1000L
        /** How often the app re-checks whether the interval elapsed. */
        private const val CHECK_INTERVAL_MS = 60L * 60L * 1000L

        fun sha256(text: String): String =
            MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
    }
}
