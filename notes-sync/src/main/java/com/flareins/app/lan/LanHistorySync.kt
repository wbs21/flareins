package com.flareins.app.lan

import com.flareins.app.data.NotesSyncSettings
import com.flareins.app.notesync.R
import com.flareins.engine.Engine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Bounded recovery-history exchange over an authenticated LAN session. */
class LanHistorySync(
    private val engineProvider: () -> Engine,
    private val settings: NotesSyncSettings,
    private val localDeviceName: String,
    private val sha256Hex: (ByteArray) -> String,
    private val onStatus: (Int, String) -> Unit,
) {
    private val engine: Engine get() = engineProvider()

    suspend fun sync(conn: LanConnection) = withContext(Dispatchers.IO) {
        val remotePathsResponse = conn.request(Message.RequestHistoryPaths, timeoutMs = 15_000)
        if (remotePathsResponse !is Message.HistoryPaths) throw LanError.HandshakeFailed
        val remotePaths = remotePathsResponse.paths.mapNotNull { path ->
            runCatching { engine.vault.normalize(path) }.getOrNull()
        }
        val localPaths = engine.recoverablePaths().mapNotNull { path ->
            runCatching { engine.vault.normalize(path) }.getOrNull()
        }
        val allPaths = (localPaths + remotePaths).distinct().sorted()
        val cursor = if (allPaths.isEmpty()) 0 else settings.lanHistoryCursor % allPaths.size
        val paths = (0 until minOf(20, allPaths.size)).map { allPaths[(cursor + it) % allPaths.size] }
        if (allPaths.isNotEmpty()) settings.lanHistoryCursor = (cursor + paths.size) % allPaths.size

        for (path in paths) {
            onStatus(R.string.sync_history_syncing, path)
            val response = conn.request(Message.HistoryRequest(path, 20), timeoutMs = 15_000)
            if (response !is Message.HistoryList) throw LanError.HandshakeFailed
            if (response.path != path) throw LanError.HandshakeFailed

            val local = engine.recoveryHistory(path, limit = 20)
            val localHashes = local.mapNotNull { it.sha256 }.toSet()
            val remoteEntries = response.entries.filter { it.path == path }
            val remoteHashes = remoteEntries.map { it.hash }.toSet()
            val toPush = local.filter { it.sha256 != null && it.sha256 !in remoteHashes }
                .take(5)
                .mapNotNull { version ->
                    val content = runCatching { engine.readRecoveryVersion(path, version.id) }.getOrNull()
                        ?: return@mapNotNull null
                    HistorySnapshot(
                        path = path,
                        id = version.id,
                        createdAt = version.createdAt,
                        content = content,
                        hash = version.sha256.orEmpty(),
                        device = version.device ?: localDeviceName,
                    )
                }
            if (toPush.isNotEmpty()) {
                val pushed = conn.request(Message.HistoryPush(toPush), timeoutMs = 30_000)
                if (pushed !is Message.HistoryPushResult) throw LanError.HandshakeFailed
            }

            for (entry in remoteEntries.filter { it.hash !in localHashes }.take(5)) {
                val content = conn.request(
                    Message.HistoryFetch(path, entry.id),
                    timeoutMs = 15_000,
                )
                if (content !is Message.HistoryContent) throw LanError.HandshakeFailed
                if (content.path != path || content.id != entry.id) continue
                val hash = sha256Hex(content.content.toByteArray(Charsets.UTF_8))
                if (hash != entry.hash || hash != content.hash) continue
                engine.importRecoveryVersion(
                    path = path,
                    content = content.content,
                    createdAt = content.createdAt,
                    remoteDevice = content.device ?: entry.device,
                    sourceId = content.sourceId ?: entry.id,
                )
            }
        }
    }
}
