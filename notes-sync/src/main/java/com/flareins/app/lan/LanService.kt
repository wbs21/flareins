package com.flareins.app.lan

import android.annotation.SuppressLint
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkRequest
import android.os.Build
import com.flareins.app.data.NotesSyncSettings
import com.flareins.app.data.RecordBaseStore
import com.flareins.app.data.SyncAuditStore
import com.flareins.app.data.SyncMetaStore
import com.flareins.app.data.VaultVerifier
import com.flareins.app.notesync.R
import com.flareins.app.lan.LanFileOps.Entry as LocalEntry
import com.flareins.engine.Engine
import com.flareins.engine.VaultPathPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.File
import java.util.Base64
import java.util.UUID

/** What the first full-vault sync is about to merge, shown before it runs. */
data class FirstSyncPreview(
    val peerName: String,
    val localFiles: Int,
    val remoteFiles: Int,
    val localOnly: Int,
    val remoteOnly: Int,
    val modified: Int,
    val localOnlySamples: List<String> = emptyList(),
    val remoteOnlySamples: List<String> = emptyList(),
    val modifiedSamples: List<String> = emptyList(),
)

/** Bidirectional, resumable LAN synchronization with visible conflict preservation. */
@SuppressLint("ObsoleteSdkInt")
class LanService(
    context: Context,
    private val engineProvider: () -> Engine,
    private val settings: NotesSyncSettings,
    private val vaultGate: Mutex = Mutex(),
    private val persistenceScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val recordMerger: RecordMerger? = null,
) {

    private val engine: Engine get() = engineProvider()
    private val appContext = context.applicationContext

    private fun text(id: Int, vararg args: Any): String = appContext.getString(id, *args)

    private val localDeviceName = listOf(Build.MANUFACTURER, Build.MODEL)
        .filter { it.isNotBlank() }
        .joinToString(" ")
        .ifBlank { "FlareIns Android" }
    private val files = LanFileOps(
        context = appContext,
        engineProvider = engineProvider,
        syncAttachments = { settings.syncAttachmentsEnabled },
    )
    private val recordBase by lazy {
        RecordBaseStore(File(files.stateRoot(), "record-base.json"))
    }
    private val historySync by lazy {
        LanHistorySync(
            engineProvider = engineProvider,
            settings = settings,
            localDeviceName = localDeviceName,
            sha256Hex = files::sha256Hex,
            onStatus = { id, arg -> _status.value = text(id, arg) },
        )
    }
    private val state = LanSyncState(context)
    private val metaStore = SyncMetaStore(context)
    private val auditStore = SyncAuditStore(context)
    private val verifier = VaultVerifier(engineProvider)
    private val discovery = LanDiscovery(
        context,
        { settings.blockedDevices },
        {
            // Permanent keys authenticate the connection, not discovery. Do not
            // use their tags to filter peers; that would broadcast a stable
            // device fingerprint. Paired phones accept every FlareIns desktop
            // and prove the key during the encrypted handshake.
            if (settings.hasPairedKey) {
                emptySet()
            } else {
                buildSet {
                    settings.syncCode.takeIf { it.isNotBlank() }?.let(LanProtocol::codeTag)
                        ?.let { add(it) }
                }
            }
        },
    )
    private val operationMutex = Mutex()
    private val autoConnectScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    init {
        LanLog.init(appContext)
        LanLog.i("LanService", "service created device=$localDeviceName")
        val connectivity = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        if (connectivity != null) {
            val callback = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    if (!settings.autoConnectEnabled ||
                        (!settings.hasPairedKey && settings.syncCode.isBlank())) return
                    if (!state.tryAcquireAutoSync()) return
                    autoConnectScope.launch { runCatching { resumeLastSession() } }
                }
            }
            // registerDefaultNetworkCallback is API 24+; on 23 watch the default
            // internet network through the API 21 overload instead.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                connectivity.registerDefaultNetworkCallback(callback)
            } else {
                val request = NetworkRequest.Builder()
                    .addCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    .build()
                connectivity.registerNetworkCallback(request, callback)
            }
        }
    }

    private var connection: LanConnection? = null
    private var currentPeer: LanDiscovery.Peer? = null

    private val _status = MutableStateFlow(text(R.string.sync_status_offline))
    val status: StateFlow<String> = _status.asStateFlow()

    private val _connected = MutableStateFlow(false)
    val connected: StateFlow<Boolean> = _connected.asStateFlow()

    private val _peers = MutableStateFlow<List<LanDiscovery.Peer>>(emptyList())
    val peers: StateFlow<List<LanDiscovery.Peer>> = _peers.asStateFlow()

    private val _conflicts = MutableStateFlow<List<SyncConflictRecord>>(emptyList())
    val conflicts: StateFlow<List<SyncConflictRecord>> = _conflicts.asStateFlow()

    private val _lastSummary = MutableStateFlow<SyncSummary?>(null)
    val lastSummary: StateFlow<SyncSummary?> = _lastSummary.asStateFlow()

    /** Non-null while the user must review and approve the first full sync. */
    private val _firstSyncPreview = MutableStateFlow<FirstSyncPreview?>(null)
    val firstSyncPreview: StateFlow<FirstSyncPreview?> = _firstSyncPreview.asStateFlow()

    fun confirmInitialSync() {
        val preview = _firstSyncPreview.value ?: return
        settings.confirmInitialSync(preview.peerName)
        _firstSyncPreview.value = null
    }

    fun cancelInitialSync() {
        _firstSyncPreview.value = null
        disconnectUnlocked()
        startDiscovery()
    }

    val isConnected: Boolean get() = connection != null

    init {
        // Must run after the StateFlows above are constructed: this coroutine
        // can execute on another thread immediately. Launching it from the
        // earlier init block left _conflicts null on real devices.
        persistenceScope.launch { _conflicts.value = state.loadConflicts() }
    }

    fun refreshConflicts() {
        persistenceScope.launch { _conflicts.value = state.loadConflicts() }
    }

    fun startDiscovery() {
        discovery.onPeers = { peers ->
            _peers.value = peers
            if (!isConnected) {
                _status.value = if (peers.isEmpty()) {
                    text(R.string.sync_status_searching)
                } else {
                    text(R.string.sync_status_found_devices, peers.size)
                }
            }
        }
        if (!isConnected) _status.value = text(R.string.sync_status_searching)
        discovery.start()
    }

    fun stopDiscovery() = discovery.stop()

    fun forgetPeer(peer: LanDiscovery.Peer) = discovery.forgetPeer(peer)

    suspend fun connect(peer: LanDiscovery.Peer) = operationMutex.withLock {
        connectUnlocked(peer)
    }

    suspend fun connectAndSync(peer: LanDiscovery.Peer): SyncSummary = operationMutex.withLock {
        if (peer.name in settings.blockedDevices) throw LanError.PeerUnavailable
        try {
            retryWithPeer(peer)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            recordSyncFailure(friendlyError(error), error)
            throw error
        }
    }

    /**
     * Explicit QR pairing. Runs on its own short-lived connection instead of
     * [operationMutex], so a background resume/sync against another desktop
     * cannot hold off the confirmation dialog this pairing needs. The issued
     * permanent key is stored here; the caller can sync normally afterwards.
     */
    suspend fun pairWith(peer: LanDiscovery.Peer): Boolean {
        if (peer.name in settings.blockedDevices) throw LanError.PeerUnavailable
        if (settings.syncCode.isBlank()) throw LanError.HandshakeFailed
        val attempt = LanConnection(
            host = peer.host,
            port = peer.port,
            syncCode = settings.syncCode,
            clientId = settings.lanClientId,
            deviceName = localDeviceName,
            onDisconnected = null,
            onPairingPending = {
                _status.value = text(R.string.sync_status_waiting_confirmation)
            },
            requestDeviceConfirmation = true,
            historySyncEnabled = settings.historySyncEnabled,
            permanentKey = null,
        )
        return try {
            attempt.open()
            if (!attempt.pairingApproved) return false
            if (settings.permanentKeyFor(peer.name).isNullOrBlank()) {
                val secret = LanProtocol.newPermanentKey()
                if (attempt.establishPermanentKey(secret)) {
                    settings.rememberPermanentKey(peer.name, secret)
                    settings.autoConnectEnabled = true
                }
            }
            true
        } finally {
            attempt.close()
        }
    }

    suspend fun syncNow(): SyncSummary = operationMutex.withLock {
        if (!settings.hasPairedKey && settings.isSyncCodeExpired()) {
            settings.syncCode = ""
            _status.value = text(R.string.sync_status_code_expired)
            throw LanError.HandshakeFailed
        }
        try {
            syncUnlocked()
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            recordSyncFailure(friendlyError(error), error)
            throw error
        }
    }

    /**
     * Called on app foreground and periodically while the process is alive.
     * The persisted base manifest makes this a file-level resume rather than a restart.
     */
    suspend fun resumeLastSession(): SyncSummary? = operationMutex.withLock {
        if (!settings.autoConnectEnabled ||
            (!settings.hasPairedKey && settings.syncCode.isBlank())) return@withLock null
        if (isConnected) {
            return@withLock runCatching { syncUnlocked() }.getOrElse {
                disconnectUnlocked()
                try {
                    retrySavedPeer()
                } catch (error: Exception) {
                    recordSyncFailure(friendlyError(error), error)
                    throw error
                }
            }
        }
        try {
            retrySavedPeer()
        } catch (error: Exception) {
            recordSyncFailure(friendlyError(error), error)
            throw error
        }
    }

    fun beginFirstConnectAttempt() {
        if (settings.lanFirstConnectDurationMs == 0L && settings.lanFirstConnectStartedAt == 0L) {
            settings.lanFirstConnectStartedAt = System.currentTimeMillis()
        }
    }

    fun firstConnectDurationMs(): Long = settings.lanFirstConnectDurationMs

    suspend fun forgetOneDevice(name: String) = operationMutex.withLock {
        val isCurrent = currentPeer?.name.equals(name, ignoreCase = true)
        settings.forgetOneDevice(name)
        if (isCurrent) disconnectUnlocked()
        discovery.clearSuppressions()
        startDiscovery()
    }

    suspend fun repairPairing() = operationMutex.withLock {
        settings.lanAutoSyncEnabled = false
        settings.autoConnectEnabled = false
        settings.lanPermanentKeys = emptyMap()
        settings.lastLanPeerName = ""
        settings.lastLanPeerHost = ""
        settings.lastLanPeerPort = 0
        currentPeer = null
        disconnectUnlocked()
        discovery.clearSuppressions()
        startDiscovery()
    }

    fun clearConflicts() {
        state.clearConflicts()
        _conflicts.value = emptyList()
    }

    fun disconnect() {
        settings.lanAutoSyncEnabled = false
        disconnectUnlocked()
        startDiscovery()
    }

    private suspend fun retrySavedPeer(): SyncSummary? {
        val peer = resolveSavedPeer() ?: return null
        return try {
            retryWithPeer(peer)
        } catch (error: Exception) {
            _status.value = text(R.string.sync_status_offline_reason, friendlyError(error))
            throw error
        }
    }

    /**
     * DHCP can move the desktop to another address. Resolve the remembered
     * device by name through discovery before falling back to the cached IP.
     */
    private suspend fun resolveSavedPeer(): LanDiscovery.Peer? {
        val saved = savedPeer() ?: return null
        _peers.value.firstOrNull { it.name == saved.name }?.let { return it }
        if (_peers.value.isEmpty()) startDiscovery()
        repeat(20) {
            delay(250)
            _peers.value.firstOrNull { it.name == saved.name }?.let { return it }
        }
        return saved
    }

    private suspend fun retryWithPeer(initial: LanDiscovery.Peer): SyncSummary {
        var peer = initial
        var lastError: Throwable? = null
        repeat(3) { attempt ->
            try {
                if (!isConnected) connectUnlocked(peer)
                return syncUnlocked()
            } catch (error: Throwable) {
                lastError = error
                LanLog.e(
                    "LanService",
                    "attempt ${attempt + 1}/3 failed for ${peer.name} ${peer.host}:${peer.port}: " +
                        "${error.javaClass.simpleName}: ${error.message}",
                    error,
                )
                disconnectUnlocked()
                if (error is LanError.HandshakeFailed ||
                    error is LanError.InitialSyncConfirmationRequired
                ) {
                    throw error
                }
                _status.value = text(R.string.sync_status_retrying, attempt + 1)
                delay((1L shl attempt) * 1_000)
                peer = refreshedPeer(peer)
            }
        }
        throw lastError ?: LanError.PeerUnavailable
    }

    private suspend fun refreshedPeer(previous: LanDiscovery.Peer): LanDiscovery.Peer {
        if (_peers.value.none { it.name == previous.name }) {
            startDiscovery()
            repeat(8) {
                delay(250)
                _peers.value.firstOrNull { it.name == previous.name }?.let { return it }
            }
        }
        return _peers.value.firstOrNull { it.name == previous.name } ?: previous
    }

    private suspend fun connectUnlocked(peer: LanDiscovery.Peer) {
        disconnectUnlocked()
        val deviceKey = settings.permanentKeyFor(peer.name)
        if (settings.syncCode.isBlank() && deviceKey.isNullOrBlank()) {
            throw LanError.HandshakeFailed
        }
        // Try this desktop's own key first; fall back to the shared code when the
        // desktop has not stored that key (e.g. an older pairing record).
        val candidates = buildList {
            deviceKey?.takeIf { it.isNotBlank() }?.let { add(it) }
            if (settings.syncCode.isNotBlank()) add(null)
        }
        var connected: LanConnection? = null
        var lastError: Throwable = LanError.HandshakeFailed
        LanLog.i(
            "LanService",
            "connect ${peer.name} ${peer.host}:${peer.port} candidates=${candidates.size} " +
                "hasDeviceKey=${!deviceKey.isNullOrBlank()} hasCode=${settings.syncCode.isNotBlank()}",
        )
        for (candidateKey in candidates) {
            var created: LanConnection? = null
            val attempt = LanConnection(
                peer.host,
                peer.port,
                settings.syncCode,
                settings.lanClientId,
                localDeviceName,
                onDisconnected = { error ->
                    if (connection === created) {
                        connection = null
                        _connected.value = false
                        _status.value = text(R.string.sync_status_connection_lost, friendlyError(error))
                        startDiscovery()
                    }
                },
                onPairingPending = {
                    _status.value = text(R.string.sync_status_waiting_confirmation)
                },
                historySyncEnabled = settings.historySyncEnabled,
                permanentKey = candidateKey,
            )
            created = attempt
            attempt.onPush = { message ->
                if (message is Message.FileRename) {
                    runCatching { applyRemoteRename(message) }
                }
            }
            try {
                attempt.open()
                connected = attempt
                // The first approval turns the entry code into a permanent pairing
                // key, so later sessions never depend on the code lifetime.
                if (attempt.pairingApproved && settings.permanentKeyFor(peer.name).isNullOrBlank()) {
                    val secret = LanProtocol.newPermanentKey()
                    if (attempt.establishPermanentKey(secret)) {
                        settings.rememberPermanentKey(peer.name, secret)
                        settings.autoConnectEnabled = true
                    }
                }
                break
            } catch (error: Exception) {
                attempt.close()
                lastError = error
                LanLog.w(
                    "LanService",
                    "candidate failed for ${peer.name}: " +
                        "${error.javaClass.simpleName}: ${error.message}",
                    error,
                )
                if (error is LanError.PairingDenied || error is LanError.PairingTimedOut) throw error
            }
        }
        val conn = connected ?: throw lastError
        connection = conn
        currentPeer = peer
        discovery.stop()
        settings.lastLanPeerName = peer.name
        settings.lastLanPeerHost = peer.host
        settings.lastLanPeerPort = peer.port
        settings.lanAutoSyncEnabled = true
        settings.autoConnectEnabled = true
        if (settings.lanFirstConnectDurationMs == 0L && settings.lanFirstConnectStartedAt > 0L) {
            settings.lanFirstConnectDurationMs =
                (System.currentTimeMillis() - settings.lanFirstConnectStartedAt).coerceAtLeast(0)
        }
        _connected.value = true
        _status.value = text(R.string.sync_status_connected, peer.name)
    }

    private fun savedPeer(): LanDiscovery.Peer? {
        val host = settings.lastLanPeerHost
        val port = settings.lastLanPeerPort
        val name = settings.lastLanPeerName
        if (host.isBlank() || port !in 1..65535 || name.isBlank()) return null
        return LanDiscovery.Peer(name, host, port)
    }

    private fun disconnectUnlocked() {
        connection?.close()
        connection = null
        currentPeer = null
        _connected.value = false
        _status.value = text(R.string.sync_status_offline)
    }

    private suspend fun syncUnlocked(): SyncSummary = vaultGate.withLock {
        withContext(Dispatchers.IO) {
        val conn = connection ?: throw LanError.NotConnected
        val response = fetchFileList(conn)
        val peerName = currentPeer?.name.orEmpty()
        if (requiresInitialSyncConfirmation(peerName)) {
            _firstSyncPreview.value = buildFirstSyncPreview(peerName, response)
            throw LanError.InitialSyncConfirmationRequired
        }
        val clockAware = conn.serverCapabilities.contains(LanProtocol.CAPABILITY_CLOCKS) &&
            response.entries.all { it.vc != null } &&
            response.tombstones.all { it.vc != null }
        val summary = when {
            clockAware -> syncClockAware(conn, response)
            conn.serverCapabilities.contains(LanProtocol.CAPABILITY_BIDIRECTIONAL) ->
                syncBidirectional(conn, response.entries)
            else -> syncPullOnly(conn, response.entries)
        }
        engine.reconcile()
        _lastSummary.value = summary
        _status.value = buildString {
            append(text(R.string.sync_status_synced))
            if (summary.uploaded > 0) append(" ↑${summary.uploaded}")
            if (summary.downloaded > 0) append(" ↓${summary.downloaded}")
            if (summary.deleted > 0) append(" −${summary.deleted}")
            if (summary.conflicts > 0) {
                append(" · ")
                append(text(R.string.sync_status_conflicts, summary.conflicts))
            }
        }
        if (settings.historySyncEnabled &&
            conn.serverCapabilities.contains(LanProtocol.CAPABILITY_HISTORY)
        ) {
            try {
                historySync.sync(conn)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                _status.value = text(R.string.sync_status_history_failed, friendlyError(error))
            }
        }
        runGcIfDue()
        val syncedAt = System.currentTimeMillis()
        settings.lanSyncMeta = LanSyncMeta(
            at = syncedAt,
            ok = true,
            message = _status.value,
            device = currentPeer?.name,
            summary = summary,
            clock = metaStore.ownClock().clocks,
        )
        currentPeer?.name?.let { name ->
            settings.lanDeviceSyncAt = settings.lanDeviceSyncAt + (name to syncedAt)
        }
        summary
        }
    }

    /**
     * Fetches the desktop manifest in bounded pages when the peer supports it,
     * falling back to the legacy single response otherwise.
     */
    private suspend fun fetchFileList(conn: LanConnection): Message.FileList {
        if (!conn.serverCapabilities.contains(LanProtocol.CAPABILITY_PAGED_LIST)) {
            val response = conn.request(Message.RequestFileList)
            return response as? Message.FileList ?: throw LanError.HandshakeFailed
        }
        val entries = mutableListOf<FileEntry>()
        val tombstones = mutableListOf<FileEntry>()
        var snapshotId: String? = null
        var cursor: String? = null
        var knowledge: VectorClock? = null
        var pages = 0
        do {
            val page = conn.request(
                Message.RequestFileListPaged(
                    snapshotId = snapshotId,
                    cursor = cursor,
                    limit = LIST_PAGE_SIZE,
                )
            )
            if (page !is Message.FileList) throw LanError.SyncFailed
            if (pages == 0) knowledge = page.knowledge
            entries += page.entries
            tombstones += page.tombstones
            snapshotId = page.snapshotId ?: snapshotId
            cursor = page.nextCursor
            pages++
            if (pages > MAX_LIST_PAGES) throw LanError.SyncFailed
        } while (cursor != null)
        return Message.FileList(entries, knowledge, tombstones, done = true)
    }

    /**
     * The first sync merges two independent vaults, so nothing is written until
     * the user approves the preview. Later syncs skip this gate.
     */
    private fun requiresInitialSyncConfirmation(peerName: String): Boolean =
        peerName.isNotBlank() && !settings.isInitialSyncConfirmed(peerName)

    private fun buildFirstSyncPreview(
        peerName: String,
        list: Message.FileList,
    ): FirstSyncPreview {
        val local = files.manifest()
        val remote = list.entries
            .filter {
                VaultPathPolicy.isSyncable(it.path) &&
                    (settings.syncAttachmentsEnabled || !it.binary)
            }
            .associateBy { it.path }
        val shared = local.keys intersect remote.keys
        val localOnlyPaths = local.keys.filter { it !in remote }.sorted()
        val remoteOnlyPaths = remote.keys.filter { it !in local }.sorted()
        val modifiedPaths = shared
            .filter { local.getValue(it).hash != remote.getValue(it).hash }
            .sorted()
        return FirstSyncPreview(
            peerName = peerName,
            localFiles = local.size,
            remoteFiles = remote.size,
            localOnly = localOnlyPaths.size,
            remoteOnly = remoteOnlyPaths.size,
            modified = modifiedPaths.size,
            localOnlySamples = localOnlyPaths.take(6),
            remoteOnlySamples = remoteOnlyPaths.take(6),
            modifiedSamples = modifiedPaths.take(6),
        )
    }

    /**
     * Causal sync for peers advertising clocks-v1. Version vectors decide the
     * winner; deletions are tombstones so a late manifest cannot resurrect them.
     * Falls back to the legacy baseHash flow for older peers.
     */
    private suspend fun syncClockAware(conn: LanConnection, list: Message.FileList): SyncSummary =
        withContext(Dispatchers.IO) {
            val node = settings.lanClientId
            val now = System.currentTimeMillis()
            list.knowledge?.let { metaStore.setPeerKnowledge("peer", it) }

            val localEntries = files.manifest()
            val localMetas = mutableMapOf<String, FileMeta>()
            val initialSync = state.loadBase().isEmpty()
            val remoteEntries = list.entries.filter { VaultPathPolicy.isSyncable(it.path) }
                .associateBy { it.path }
            // First sync preserves both sides and never deletes. A tombstone is
            // only meaningful once this device has a committed baseline.
            val remoteTombstones = if (initialSync) {
                emptyMap()
            } else {
                list.tombstones.filter { VaultPathPolicy.isSyncable(it.path) }
                    .associateBy { it.path }
            }
            val stored = metaStore.load()
            val localTombstones = if (initialSync) {
                mutableMapOf()
            } else {
                stored.metas
                    .filterValues { it.isTombstone && VaultPathPolicy.isSyncable(it.path) }
                    .toMutableMap()
            }

            if (!initialSync) {
                stored.metas.values
                    .filter { meta ->
                        !meta.isTombstone &&
                            meta.path !in localEntries &&
                            VaultPathPolicy.isSyncable(meta.path) &&
                            (settings.syncAttachmentsEnabled || VaultPathPolicy.isText(meta.path))
                    }
                    .forEach { missing ->
                        val tombstone = FileMeta(
                            path = missing.path,
                            state = FileState.DELETED,
                            vc = metaStore.nextClock(node),
                            hash = "",
                            size = 0L,
                            updatedBy = node,
                            updatedAt = now,
                        )
                        metaStore.set(tombstone)
                        localTombstones[missing.path] = tombstone
                    }
            }

            for ((path, entry) in localEntries) {
                val result = reconcileLocalMeta(
                    path = path,
                    hash = entry.hash,
                    size = engine.vault.signature(path)?.size ?: 0L,
                    existing = stored.metas[path],
                    node = node,
                    now = now,
                    nextClock = { metaStore.nextClock(node) },
                )
                if (result.changed) metaStore.set(result.meta)
                localMetas[path] = result.meta
            }

            fun remoteMeta(entry: FileEntry): FileMeta = FileMeta(
                path = entry.path,
                state = entry.state ?: FileState.LIVE,
                vc = entry.vc ?: VectorClock(),
                hash = entry.hash,
                size = engine.vault.signature(entry.path)?.size ?: 0L,
                updatedBy = entry.updatedBy ?: "peer",
                updatedAt = entry.mtime,
            )

            var uploaded = 0
            var downloaded = 0
            var deleted = 0
            var conflicts = 0
            val paths = (localEntries.keys + remoteEntries.keys + remoteTombstones.keys + localTombstones.keys)
                .distinct()
                .sorted()
            val remoteMetas = paths.associateWith { path ->
                remoteEntries[path]?.let(::remoteMeta)
                    ?: remoteTombstones[path]?.let(::remoteMeta)
            }
            val base = state.loadBase().toMutableMap()
            // A peer that has never seen a tombstone journal must fetch it
            // before the record merge, or its first upload could resurrect
            // records that the other side already deleted.
            recordMerger?.journalPaths()?.forEach { journal ->
                val remote = remoteEntries[journal] ?: return@forEach
                if (engine.vault.exists(journal)) return@forEach
                val downloadedNow = runCatching { download(conn, remote) }.isSuccess
                if (downloadedNow) {
                    metaStore.set(remoteMeta(remote))
                    base[journal] = remote.hash
                }
            }
            val recordStats = mergeRecordFiles(
                conn = conn,
                paths = paths,
                localEntries = localEntries,
                remoteEntries = remoteEntries,
                localMetas = localMetas,
                localTombstones = localTombstones,
                remoteMetas = remoteMetas,
                base = base,
                node = node,
                now = now,
            )
            uploaded += recordStats.uploaded
            downloaded += recordStats.downloaded
            deleted += recordStats.deleted
            val decisions = paths.associateWith { path ->
                if (path in recordStats.handled) return@associateWith null
                val remote = remoteMetas[path] ?: return@associateWith null
                decideSync(
                    localMetas[path] ?: localTombstones[path],
                    remote,
                    base[path],
                )
            }
            val causalDeletes = paths.filter { path ->
                localEntries.containsKey(path) &&
                    remoteEntries[path] == null &&
                    remoteTombstones[path] != null &&
                    decisions[path] == SyncDecision.ApplyRemote
            }
            val bulkDelete = causalDeletes.size >= BULK_DELETE_MIN_FILES &&
                causalDeletes.size * 100 >= maxOf(localEntries.size, 1) * BULK_DELETE_PERCENT
            val protectedDeletes = if (bulkDelete) causalDeletes.toSet() else emptySet()
            files.snapshot(
                paths.filter { path ->
                    decisions[path] == SyncDecision.ApplyRemote &&
                        localEntries.containsKey(path) &&
                        path !in protectedDeletes
                },
            )

            for (path in paths) {
                val entry = localEntries[path]
                val mine = localMetas[path] ?: localTombstones[path]
                val theirs = remoteMetas[path]
                if (theirs == null) {
                    if (mine != null && !mine.isTombstone && entry != null) {
                        val conflict = uploadOrChunk(conn, entry, null, vc = mine.vc, base = base)
                        if (conflict == null) {
                            metaStore.set(mine)
                            uploaded++
                        } else {
                            conflicts++
                        }
                    }
                    continue
                }
                if (path in protectedDeletes) {
                    val copy = preserveDeleteConflict(path, entry, now)
                    state.addConflict(
                        SyncConflictRecord(
                            path = path,
                            conflictPath = copy,
                            kind = "bulk-delete-guard",
                            localHash = entry?.hash,
                            remoteHash = theirs.hash,
                            localMtime = entry?.mtime,
                            remoteMtime = theirs.updatedAt,
                            createdAt = now,
                            localVc = mine?.vc,
                            remoteVc = theirs.vc,
                            localState = mine?.state,
                            remoteState = theirs.state,
                            conflictType = ConflictType.DELETE_MODIFY,
                        ),
                    )
                    conflicts++
                    continue
                }
                when (val decision = decisions[path]) {
                    null -> continue
                    SyncDecision.SkipIdentical -> {
                        if (mine != null) {
                            metaStore.set(mine.copy(vc = mine.vc.merge(theirs.vc)))
                        }
                        base[path] = theirs.hash
                    }
                    SyncDecision.ApplyRemote -> {
                        val remote = remoteEntries[path]
                        if (remote != null) {
                            download(conn, remote)
                            metaStore.set(
                                theirs.copy(
                                    size = engine.vault.signature(path)?.size ?: 0L,
                                ),
                            )
                            base[path] = remote.hash
                            audit(path, "put", source = "peer", vc = theirs.vc, hash = theirs.hash)
                            downloaded++
                        } else {
                            if (entry != null && engine.vault.exists(path)) {
                                deleteLocal(path, base)
                                audit(path, "delete", source = "peer", vc = theirs.vc)
                                deleted++
                            }
                            metaStore.set(theirs)
                        }
                    }
                    SyncDecision.ApplyLocal -> {
                        val winning = mine ?: continue
                        if (winning.isTombstone) {
                            val deletedRemote = deleteRemote(
                                conn, path, "", base = base,
                                vc = winning.vc,
                            )
                            if (deletedRemote) deleted++ else conflicts++
                        } else if (entry != null) {
                            val conflict = uploadOrChunk(conn, entry, null, vc = winning.vc, base = base)
                            if (conflict == null) {
                                metaStore.set(winning)
                                audit(path, "put", vc = winning.vc, hash = winning.hash)
                                uploaded++
                            } else {
                                conflicts++
                            }
                        }
                    }
                    is SyncDecision.MergeTombstone -> metaStore.set(decision.meta)
                    is SyncDecision.Conflict -> {
                        val localCopy = if (mine != null && !mine.isTombstone && entry != null) {
                            val copy = files.conflictPath(path)
                            runCatching {
                                preserveLocalConflict(entry, copy)
                                val copied = engine.vault.readBytes(copy)
                                val localMeta = reconcileLocalMeta(
                                    path = copy,
                                    hash = files.sha256Hex(copied),
                                    size = copied.size.toLong(),
                                    existing = metaStore.meta(copy),
                                    node = node,
                                    now = now,
                                    nextClock = { metaStore.nextClock(node) },
                                )
                                metaStore.set(localMeta.meta)
                                copy
                            }.getOrNull()
                        } else null
                        val remoteLive = remoteEntries[path]
                        val remoteCopy = if (remoteLive != null) {
                            preserveRemoteConflict(conn, remoteLive, now)
                        } else null
                        state.addConflict(
                            SyncConflictRecord(
                                path = path,
                                conflictPath = localCopy,
                                remoteConflictPath = remoteCopy,
                                kind = decision.type.raw,
                                localHash = mine?.hash,
                                remoteHash = theirs?.hash,
                                localMtime = mine?.updatedAt,
                                remoteMtime = theirs?.updatedAt,
                                createdAt = now,
                                localVc = mine?.vc,
                                remoteVc = theirs?.vc,
                                localState = mine?.state,
                                remoteState = theirs?.state,
                                conflictType = decision.type,
                            ),
                        )
                        audit(path, "conflict", source = "peer", vc = theirs.vc, detail = decision.reason)
                        conflicts++
                    }
                }
            }
            audit("sync", "sync", detail = "causal pass")
            updateActiveConflictState()
            state.saveBase(base)
            if (recordMerger != null) {
                val conflictPaths = state.loadConflicts()
                    .filterNot { it.resolved }
                    .mapTo(mutableSetOf()) { it.path }
                (localEntries.keys + remoteEntries.keys).forEach { path ->
                    if (!recordMerger.handles(path) || path in conflictPaths) return@forEach
                    if (!engine.vault.exists(path)) return@forEach
                    runCatching { engine.vault.read(path) }.getOrNull()
                        ?.let { recordBase.save(path, it) }
                }
            }
            SyncSummary(uploaded, downloaded, deleted, conflicts)
        }

    private data class RecordMergeStats(
        val uploaded: Int = 0,
        val downloaded: Int = 0,
        val deleted: Int = 0,
        val handled: Set<String> = emptySet(),
    )

    /**
     * Task/check-in/account files are merged record by record before any
     * file-level decision. The merged text is deterministic, so the client can
     * publish it with a clock that dominates both sides and the desktop accepts
     * it as the next version instead of creating a conflict copy.
     *
     * [RecordBaseStore] keeps the last synced text, which lets the record
     * merger distinguish "new record" from "record deleted on the other side".
     * A file tombstone on one side deletes the whole record file only when the
     * other side still matches the baseline; a concurrent edit wins instead.
     */
    private suspend fun mergeRecordFiles(
        conn: LanConnection,
        paths: List<String>,
        localEntries: Map<String, LocalEntry>,
        remoteEntries: Map<String, FileEntry>,
        localMetas: Map<String, FileMeta>,
        localTombstones: Map<String, FileMeta>,
        remoteMetas: Map<String, FileMeta?>,
        base: MutableMap<String, String>,
        node: String,
        now: Long,
    ): RecordMergeStats {
        val merger = recordMerger ?: return RecordMergeStats()
        var uploaded = 0
        var downloaded = 0
        var deleted = 0
        val handled = mutableSetOf<String>()
        for (path in paths) {
            if (!merger.handles(path)) continue
            val local = localEntries[path]
            val remote = remoteEntries[path]
            val mine = localMetas[path] ?: localTombstones[path]
            val theirs = remoteMetas[path]

            if (local != null && remote != null) {
                if (local.hash == remote.hash) {
                    runCatching { engine.vault.read(path) }.getOrNull()
                        ?.let { recordBase.save(path, it) }
                    continue
                }
                val response = fetchRecordContent(conn, remote) ?: continue
                val localText = runCatching { engine.vault.read(path) }.getOrNull() ?: continue
                val merged = runCatching {
                    merger.merge(path, recordBase.load(path), localText, response)
                }.getOrNull() ?: continue
                val mergedBytes = merged.toByteArray(Charsets.UTF_8)
                val mergedHash = files.sha256Hex(mergedBytes)
                val mergedVc = (mine?.vc ?: VectorClock())
                    .merge(theirs?.vc ?: VectorClock())
                    .merge(metaStore.nextClock(node))
                if (mergedHash != local.hash) {
                    writeRecordText(path, merged)
                    downloaded++
                }
                val meta = liveRecordMeta(path, mergedHash, mergedBytes.size.toLong(), mergedVc, node, now)
                if (mergedHash == remote.hash) {
                    metaStore.set(meta)
                    base[path] = mergedHash
                } else if (!uploadRecord(conn, path, mergedHash, mergedVc)) {
                    continue
                } else {
                    metaStore.set(meta)
                    base[path] = mergedHash
                    uploaded++
                }
                recordBase.save(path, merged)
                handled += path
                continue
            }

            if (local != null && theirs?.isTombstone == true) {
                // Remote deleted the file. An unchanged local file follows the
                // deletion; a local edit wins and is published again.
                if (base[path] == local.hash) {
                    deleteLocal(path, base)
                    recordBase.remove(path)
                    deleted++
                } else {
                    val mergedVc = (mine?.vc ?: VectorClock())
                        .merge(theirs.vc)
                        .merge(metaStore.nextClock(node))
                    if (!uploadRecord(conn, path, local.hash, mergedVc)) continue
                    metaStore.set(
                        liveRecordMeta(
                            path,
                            local.hash,
                            engine.vault.signature(path)?.size ?: 0L,
                            mergedVc,
                            node,
                            now,
                        ),
                    )
                    base[path] = local.hash
                    runCatching { engine.vault.read(path) }.getOrNull()
                        ?.let { recordBase.save(path, it) }
                    uploaded++
                }
                handled += path
                continue
            }

            if (remote != null && mine?.isTombstone == true) {
                // Local deleted the file. If the remote copy is unchanged the
                // deletion propagates; otherwise the remote edit wins.
                if (base[path] == remote.hash) {
                    val removed = runCatching {
                        deleteRemote(conn, path, base[path].orEmpty(), base, mine.vc)
                    }.getOrDefault(false)
                    if (removed) {
                        recordBase.remove(path)
                        deleted++
                        handled += path
                    }
                } else {
                    download(conn, remote, preserveLocalConflict = false)
                    val mergedVc = mine.vc
                        .merge(theirs?.vc ?: VectorClock())
                        .merge(metaStore.nextClock(node))
                    metaStore.set(
                        liveRecordMeta(
                            path,
                            remote.hash,
                            engine.vault.signature(path)?.size ?: 0L,
                            mergedVc,
                            node,
                            now,
                        ),
                    )
                    base[path] = remote.hash
                    runCatching { engine.vault.read(path) }.getOrNull()
                        ?.let { recordBase.save(path, it) }
                    downloaded++
                    handled += path
                }
            }
        }
        return RecordMergeStats(
            uploaded = uploaded,
            downloaded = downloaded,
            deleted = deleted,
            handled = handled,
        )
    }

    private suspend fun fetchRecordContent(conn: LanConnection, remote: FileEntry): String? {
        val response = runCatching {
            conn.request(Message.FileRequest(remote.path), timeoutMs = 30_000)
        }.getOrNull()
        if (response !is Message.FileContent ||
            response.path != remote.path ||
            response.hash != remote.hash ||
            response.encoding == "base64"
        ) {
            return null
        }
        return response.content
    }

    private fun liveRecordMeta(
        path: String,
        hash: String,
        size: Long,
        vc: VectorClock,
        node: String,
        now: Long,
    ): FileMeta = FileMeta(
        path = path,
        state = FileState.LIVE,
        vc = vc,
        hash = hash,
        size = size,
        updatedBy = node,
        updatedAt = now,
    )

    private suspend fun uploadRecord(
        conn: LanConnection,
        path: String,
        hash: String,
        vc: VectorClock,
    ): Boolean {
        val entry = LocalEntry(
            path = path,
            hash = hash,
            mtime = engine.vault.signature(path)?.mtimeMs ?: System.currentTimeMillis(),
            binary = false,
        )
        val conflict = try {
            uploadOrChunk(conn, entry, null, vc = vc)
        } catch (_: Exception) {
            return false
        }
        return conflict == null
    }

    private fun writeRecordText(path: String, text: String) {
        if (engine.vault.exists(path)) engine.updateNote(path, text)
        else engine.createNote(path, text)
    }

    /** Publishes a resolved conflict's dominating version to the connected peer. */
    suspend fun broadcastResolution(meta: FileMeta) {
        val conn = connection ?: return
        if (!conn.serverCapabilities.contains(LanProtocol.CAPABILITY_CLOCKS)) return
        runCatching {
            operationMutex.withLock {
                if (meta.isTombstone) {
                    deleteRemote(conn, meta.path, "", base = state.loadBase().toMutableMap())
                } else {
                    val signature = engine.vault.signature(meta.path)
                    if (signature != null) {
                        val bytes = engine.vault.readBytes(meta.path)
                        val text = VaultPathPolicy.isText(meta.path)
                        val content = if (text) {
                            String(bytes, Charsets.UTF_8)
                        } else {
                            Base64.getEncoder().encodeToString(bytes)
                        }
                        conn.request(
                            Message.FileUpload(
                                path = meta.path,
                                content = content,
                                hash = meta.hash,
                                mtime = signature.mtimeMs,
                                encoding = if (text) "utf8" else "base64",
                                vc = meta.vc,
                                author = settings.lanClientId,
                            ),
                        )
                    }
                }
            }
        }
    }

    private suspend fun uploadOrChunk(
        conn: LanConnection,
        entry: LocalEntry,
        baseHash: String?,
        vc: VectorClock? = null,
        base: MutableMap<String, String>? = null,
    ): SyncConflictRecord? {
        val effectiveBase = base ?: state.loadBase().toMutableMap()
        val bytes = engine.vault.readBytes(entry.path)
        if (bytes.size <= CHUNK_THRESHOLD ||
            !conn.serverCapabilities.contains(LanProtocol.CAPABILITY_CHUNKS)
        ) {
            return upload(conn, entry, baseHash, base = effectiveBase, vc = vc)
        }
        val transferId = UUID.randomUUID().toString()
        val total = (bytes.size + CHUNK_SIZE - 1) / CHUNK_SIZE
        val hash = files.sha256Hex(bytes)
        conn.request(
            Message.FileChunkStart(
                path = entry.path, transferId = transferId, size = bytes.size.toLong(),
                total = total, hash = hash, baseHash = baseHash,
                mtime = engine.vault.signature(entry.path)?.mtimeMs ?: System.currentTimeMillis(),
                encoding = if (entry.binary) "base64" else "utf8", vc = vc,
            ),
        )
        for (index in 0 until total) {
            val slice = bytes.copyOfRange(index * CHUNK_SIZE, minOf((index + 1) * CHUNK_SIZE, bytes.size))
            val ack = conn.request(
                Message.FileChunk(transferId, index, Base64.getEncoder().encodeToString(slice)),
            )
            if (ack !is Message.FileChunkAck || !ack.accepted) {
                throw LanError.SyncFailed
            }
        }
        val response = conn.request(Message.FileChunkEnd(transferId), timeoutMs = 30_000)
        return handleUploadResponse(
            conn = conn,
            entry = entry,
            response = response,
            base = effectiveBase,
        )
    }


    private fun applyRemoteRename(message: Message.FileRename) {
        if (!VaultPathPolicy.isSyncable(message.from) || !VaultPathPolicy.isSyncable(message.to)) return
        if (!engine.vault.exists(message.from)) return
        if (engine.vault.exists(message.to)) return
        val bytes = engine.vault.readBytes(message.from)
        val hash = files.sha256Hex(bytes)
        if (VaultPathPolicy.isMarkdown(message.to)) {
            engine.createNote(message.to, String(bytes, Charsets.UTF_8))
        } else {
            engine.vault.writeBytes(ByteArrayInputStream(bytes), message.to)
        }
        if (VaultPathPolicy.isMarkdown(message.from)) engine.purgeNote(message.from)
        else engine.vault.remove(message.from)
        val clock = (message.vc ?: VectorClock()).merge(metaStore.nextClock(settings.lanClientId))
        metaStore.tombstone(message.from, clock, "peer", System.currentTimeMillis())
        metaStore.set(
            FileMeta(
                path = message.to,
                state = FileState.LIVE,
                vc = clock,
                hash = hash,
                size = bytes.size.toLong(),
                updatedBy = "peer",
                updatedAt = System.currentTimeMillis(),
                renamedFrom = message.from,
            ),
        )
        audit(message.to, "rename", source = "peer", vc = clock, hash = hash)
    }

    /** Daily tombstone GC, gated by a clean full-vault verification. */
    private fun runGcIfDue() {
        val now = System.currentTimeMillis()
        if (now - settings.lastSyncGcAt < 24 * 60 * 60 * 1000L) return
        if (state.loadConflicts().any { !it.resolved }) {
            _status.value = _status.value + text(R.string.sync_status_gc_delayed)
            return
        }
        val state = metaStore.load()
        val issues = verifier.verify(state.metas)
        if (issues.isNotEmpty()) {
            _status.value = _status.value + text(R.string.sync_status_gc_skipped, issues.size)
            return
        }
        val knowledge = state.peerKnowledge.values + state.ownClock
        val minVector = VectorClock.minimum(knowledge)
        val removed = metaStore.collectTombstones(
            minVector,
            now - RecordMerger.TOMBSTONE_GRACE_MS,
        )
        val oldestPeerSync = settings.lanDeviceSyncAt.values.minOrNull() ?: Long.MAX_VALUE
        val recordRemoved = recordMerger?.collectTombstones(oldestPeerSync, now) ?: 0
        settings.lastSyncGcAt = now
        if (removed > 0 || recordRemoved > 0) {
            audit(
                "gc",
                "gc",
                detail = "collected $removed file and $recordRemoved record tombstones",
            )
        }
    }

    private fun audit(
        path: String,
        op: String,
        source: String = settings.lanClientId,
        vc: VectorClock? = null,
        hash: String? = null,
        detail: String? = null,
    ) {
        auditStore.add(
            SyncAuditRecord(
                id = UUID.randomUUID().toString(),
                path = path,
                op = op,
                source = source,
                vc = vc,
                hash = hash,
                detail = detail,
            ),
        )
    }

    /** Exchanges bounded recovery snapshots over the existing encrypted session. */
    private suspend fun syncBidirectional(
        conn: LanConnection,
        remoteEntries: List<FileEntry>,
    ): SyncSummary {
        val local = files.manifest()
        val remote = remoteEntries
            .filter { settings.syncAttachmentsEnabled || !it.binary }
            .associateBy { it.path }
        val now = System.currentTimeMillis()
        val base = state.loadBase()
        val paths = (local.keys + remote.keys + base.keys).sorted()
        files.snapshot(
            paths.filter { path ->
                val localEntry = local[path] ?: return@filter false
                remote[path]?.hash != localEntry.hash
            },
        )
        val remoteDeletes = paths.filter { local.containsKey(it) && !remote.containsKey(it) }
        val bulkDelete = remoteDeletes.size >= BULK_DELETE_MIN_FILES &&
            remoteDeletes.size * 100 >= maxOf(local.size, 1) * BULK_DELETE_PERCENT
        val protectedDeletes = if (bulkDelete) remoteDeletes.toSet() else emptySet()
        var uploaded = 0
        var downloaded = 0
        var deleted = 0
        var conflicts = 0

        for ((index, path) in paths.withIndex()) {
            _status.value = text(R.string.sync_status_syncing, index + 1, paths.size)
            val localEntry = local[path]
            val remoteEntry = remote[path]
            val baseHash = base[path]
            val localHash = localEntry?.hash
            val remoteHash = remoteEntry?.hash

            when {
                localHash == remoteHash -> {
                    updateBase(base, path, remoteHash)
                }

                localHash == null && remoteEntry != null -> {
                    when {
                        baseHash == null -> {
                            download(conn, remoteEntry)
                            base[path] = remoteEntry.hash
                            downloaded++
                        }
                        baseHash == remoteHash -> {
                            if (deleteRemote(conn, path, baseHash, base)) {
                                deleted++
                            } else {
                                conflicts++
                            }
                        }
                        else -> {
                            download(conn, remoteEntry)
                            base[path] = remoteEntry.hash
                            downloaded++
                            recordConflict(path, null, "delete-vs-modify", null, remoteHash)
                            conflicts++
                        }
                    }
                }

                localEntry != null && remoteEntry == null -> {
                    when {
                        baseHash == null -> {
                            upload(conn, localEntry, null, base)
                            uploaded++
                        }
                        baseHash == localHash -> {
                            if (path in protectedDeletes) {
                                val copy = preserveDeleteConflict(path, localEntry, now)
                                recordConflict(
                                    path = path,
                                    conflictPath = copy,
                                    kind = "bulk-delete-guard",
                                    localHash = localHash,
                                    remoteHash = null,
                                    localState = FileState.LIVE,
                                    remoteState = FileState.DELETED,
                                    conflictType = ConflictType.DELETE_MODIFY,
                                )
                                conflicts++
                            } else {
                                deleteLocal(path, base)
                                deleted++
                            }
                        }
                        else -> {
                            // Desktop deleted while the phone has edits: keep both and
                            // let the user decide instead of resurrecting the deletion.
                            val copy = preserveDeleteConflict(path, localEntry, now)
                            recordConflict(
                                path = path,
                                conflictPath = copy,
                                kind = "delete-vs-modify",
                                localHash = localHash,
                                remoteHash = null,
                                localState = FileState.LIVE,
                                remoteState = FileState.DELETED,
                                conflictType = ConflictType.DELETE_MODIFY,
                            )
                            conflicts++
                        }
                    }
                }

                localEntry != null && remoteEntry != null -> {
                    when {
                        baseHash == localHash -> {
                            download(conn, remoteEntry)
                            base[path] = remoteEntry.hash
                            downloaded++
                        }
                        baseHash == remoteHash -> {
                            val conflict = upload(conn, localEntry, baseHash, base)
                            if (conflict != null) {
                                conflicts++
                            } else {
                                uploaded++
                            }
                        }
                        else -> {
                            val conflict = upload(conn, localEntry, baseHash, base)
                            if (conflict != null) conflicts++ else uploaded++
                        }
                    }
                }
            }
            state.saveBase(base)
        }

        updateActiveConflictState()
        return SyncSummary(uploaded, downloaded, deleted, conflicts)
    }

    private suspend fun syncPullOnly(
        conn: LanConnection,
        remoteEntries: List<FileEntry>,
    ): SyncSummary {
        val local = files.manifest()
        val base = state.loadBase()
        var downloaded = 0
        for (entry in remoteEntries.filter { settings.syncAttachmentsEnabled || !it.binary }) {
            if (local[entry.path]?.hash == entry.hash) {
                updateBase(base, entry.path, entry.hash)
                continue
            }
            download(conn, entry, preserveLocalConflict = true)
            base[entry.path] = entry.hash
            state.saveBase(base)
            downloaded++
        }
        return SyncSummary(downloaded = downloaded)
    }

    private suspend fun upload(
        conn: LanConnection,
        entry: LocalEntry,
        baseHash: String?,
        base: MutableMap<String, String>,
        vc: VectorClock? = null,
    ): SyncConflictRecord? {
        val content = if (entry.binary) {
            Base64.getEncoder().encodeToString(engine.vault.readBytes(entry.path))
        } else {
            engine.vault.read(entry.path)
        }
        val response = conn.request(
            Message.FileUpload(
                path = entry.path,
                content = content,
                hash = entry.hash,
                mtime = entry.mtime,
                encoding = if (entry.binary) "base64" else "utf8",
                baseHash = baseHash,
                vc = vc,
                author = if (vc != null) settings.lanClientId else null,
            ),
            timeoutMs = 30_000,
        )
        return handleUploadResponse(conn, entry, response, base)
    }

    private suspend fun handleUploadResponse(
        conn: LanConnection,
        entry: LocalEntry,
        response: Message,
        base: MutableMap<String, String>,
    ): SyncConflictRecord? {
        if (response !is Message.FileUploadResult) {
            if (response is Message.ErrorMessage) throw IllegalStateException(response.detail)
            throw LanError.HandshakeFailed
        }
        if (response.path != entry.path) throw LanError.HandshakeFailed
        if (response.accepted) {
            base[entry.path] = entry.hash
            return null
        }

        // The desktop's conflict path is its own local file name; always keep our
        // version under our own JSON name so it cannot appear as a note.
        val conflictPath = files.conflictPath(entry.path)
        preserveLocalConflict(entry, conflictPath)
        if (response.hash != null && response.hash != entry.hash) {
            download(
                conn,
                FileEntry(entry.path, response.hash, System.currentTimeMillis(), entry.binary),
                preserveLocalConflict = false,
            )
            base[entry.path] = response.hash
        } else {
            // Rejected without an authoritative hash: forget the base so the same
            // conflict is not re-recorded on every subsequent sync.
            base.remove(entry.path)
        }
        val conflict = SyncConflictRecord(
            path = entry.path,
            conflictPath = conflictPath,
            kind = "both-modified",
            localHash = entry.hash,
            remoteHash = response.hash,
            localMtime = entry.mtime,
            createdAt = System.currentTimeMillis(),
        )
        state.addConflict(conflict)
        updateActiveConflictState()
        return conflict
    }

    private suspend fun download(
        conn: LanConnection,
        entry: FileEntry,
        preserveLocalConflict: Boolean = false,
    ) {
        val response = conn.request(Message.FileRequest(entry.path), timeoutMs = 30_000)
        if (response !is Message.FileContent) {
            if (response is Message.ErrorMessage) throw IllegalStateException(response.detail)
            throw LanError.HandshakeFailed
        }
        if (response.path != entry.path) throw LanError.HandshakeFailed
        if (response.hash != entry.hash) throw LanError.HandshakeFailed
        if (entry.binary || response.encoding == "base64") {
            val conflictPath = if (preserveLocalConflict && engine.vault.exists(entry.path)) {
                files.conflictPath(entry.path)
            } else {
                null
            }
            if (conflictPath != null) {
                preserveCurrentFile(entry.path, conflictPath)
                state.addConflict(
                    SyncConflictRecord(
                        path = entry.path,
                        conflictPath = conflictPath,
                        kind = "pull-overwrite",
                        localHash = files.sha256Hex(engine.vault.readBytes(entry.path)),
                        remoteHash = entry.hash,
                        localMtime = engine.vault.signature(entry.path)?.mtimeMs,
                        remoteMtime = entry.mtime,
                        createdAt = System.currentTimeMillis(),
                    ),
                )
                updateActiveConflictState()
            }
            val bytes = Base64.getDecoder().decode(response.content)
            val asset = engine.importAsset(
                input = ByteArrayInputStream(bytes),
                path = entry.path,
                name = entry.path.substringAfterLast('/'),
                mime = files.mimeType(entry.path),
            )
            files.cacheAttachment(asset.path, asset.name, asset.hash)
        } else {
            if (preserveLocalConflict && engine.vault.exists(entry.path)) {
                val path = files.conflictPath(entry.path)
                engine.createNote(path, engine.vault.read(entry.path))
                state.addConflict(
                    SyncConflictRecord(
                        path = entry.path,
                        conflictPath = path,
                        kind = "pull-overwrite",
                        localHash = files.sha256Hex(engine.vault.read(entry.path).toByteArray()),
                        remoteHash = entry.hash,
                        createdAt = System.currentTimeMillis(),
                    ),
                )
                updateActiveConflictState()
            }
            if (engine.vault.exists(entry.path)) {
                engine.updateNote(entry.path, response.content)
            } else {
                engine.createNote(entry.path, response.content)
            }
        }
    }

    private suspend fun deleteRemote(
        conn: LanConnection,
        path: String,
        baseHash: String,
        base: MutableMap<String, String>,
        vc: VectorClock? = null,
    ): Boolean {
        val response = conn.request(Message.FileDelete(path, baseHash, vc))
        if (response is Message.FileDeleteResult && response.deleted) {
            base.remove(path)
            return true
        }
        if (response is Message.FileDeleteResult && response.currentHash != null) {
            recordConflict(path, null, "delete-conflict", null, response.currentHash)
            download(
                conn,
                FileEntry(path, response.currentHash, System.currentTimeMillis(), !VaultPathPolicy.isMarkdown(path)),
                preserveLocalConflict = false,
            )
            base[path] = response.currentHash
            return false
        }
        throw LanError.SyncFailed
    }

    private fun deleteLocal(path: String, base: MutableMap<String, String>) {
        if (engine.vault.exists(path)) {
            metaStore.tombstone(path, metaStore.nextClock(settings.lanClientId), settings.lanClientId, System.currentTimeMillis())
            files.trash(path)
            if (VaultPathPolicy.isMarkdown(path)) {
                engine.purgeNote(path)
            } else {
                engine.vault.remove(path)
            }
            if (engine.vault.exists(path)) {
                throw IllegalStateException("local delete failed: $path")
            }
        }
        base.remove(path)
    }

    private fun preserveLocalConflict(entry: LocalEntry, conflictPath: String) {
        com.flareins.app.data.ConflictCopyStore.write(
            engine = engine,
            sourcePath = entry.path,
            targetPath = conflictPath,
            content = engine.vault.readBytes(entry.path),
            encoding = if (entry.binary) "base64" else "utf8",
        )
    }

    /**
     * Fetches the remote version while the peer is still connected and stores it
     * next to the local copy. Without it "Keep remote" had no remote bytes to
     * apply and used to push the local file back over the remote one.
     */
    private suspend fun preserveRemoteConflict(
        conn: LanConnection,
        remote: FileEntry,
        now: Long,
    ): String? = runCatching<String?> {
        val response = conn.request(Message.FileRequest(remote.path), timeoutMs = 30_000)
        if (response !is Message.FileContent ||
            response.path != remote.path ||
            response.hash != remote.hash
        ) {
            return@runCatching null
        }
        val encoding = if (remote.binary || response.encoding == "base64") "base64" else "utf8"
        val bytes = if (encoding == "base64") {
            Base64.getDecoder().decode(response.content)
        } else {
            response.content.toByteArray(Charsets.UTF_8)
        }
        val copy = files.conflictPath(remote.path, now)
        com.flareins.app.data.ConflictCopyStore.write(
            engine = engine,
            sourcePath = remote.path,
            targetPath = copy,
            content = bytes,
            encoding = encoding,
            createdAt = now,
            side = "remote",
            kind = "remote-version",
            remoteHash = remote.hash,
        )
        copy
    }.getOrNull()

    /**
     * Fallback for conflicts recorded before remote copies were stored. Only
     * works while the desktop is connected, and only when the hashes match.
     */
    suspend fun fetchConflictContent(path: String, expectedHash: String?): ByteArray? {
        val conn = connection ?: return null
        val response = runCatching {
            conn.request(Message.FileRequest(path), timeoutMs = 30_000)
        }.getOrNull() ?: return null
        if (response !is Message.FileContent || response.path != path) return null
        if (expectedHash != null && response.hash != expectedHash) return null
        return if (response.encoding == "base64") {
            Base64.getDecoder().decode(response.content)
        } else {
            response.content.toByteArray(Charsets.UTF_8)
        }
    }

    private fun preserveCurrentFile(path: String, conflictPath: String) {
        com.flareins.app.data.ConflictCopyStore.write(
            engine = engine,
            sourcePath = path,
            targetPath = conflictPath,
            content = engine.vault.readBytes(path),
            encoding = if (VaultPathPolicy.isText(path)) "utf8" else "base64",
        )
    }

    private fun recordConflict(
        path: String,
        conflictPath: String?,
        kind: String,
        localHash: String?,
        remoteHash: String?,
        localState: FileState? = null,
        remoteState: FileState? = null,
        conflictType: ConflictType? = null,
    ) {
        state.addConflict(
            SyncConflictRecord(
                path = path,
                conflictPath = conflictPath,
                kind = kind,
                localHash = localHash,
                remoteHash = remoteHash,
                createdAt = System.currentTimeMillis(),
                localState = localState,
                remoteState = remoteState,
                conflictType = conflictType,
            ),
        )
        updateActiveConflictState()
    }

    /** Preserves the local version before a remote delete so the user can choose later. */
    private fun preserveDeleteConflict(path: String, entry: LocalEntry?, now: Long): String? {
        if (entry == null || !engine.vault.exists(path)) return null
        val copy = files.conflictPath(path)
        return runCatching {
            preserveLocalConflict(entry, copy)
            val preserved = engine.vault.readBytes(copy)
            val meta = reconcileLocalMeta(
                path = copy,
                hash = files.sha256Hex(preserved),
                size = preserved.size.toLong(),
                existing = metaStore.meta(copy),
                node = settings.lanClientId,
                now = now,
                nextClock = { metaStore.nextClock(settings.lanClientId) },
            )
            metaStore.set(meta.meta)
            copy
        }.getOrNull()
    }

    private fun updateActiveConflictState() {
        // Resolved records stay in the store as an audit trail but must not keep
        // showing up as actionable conflicts in Settings.
        _conflicts.value = state.loadConflicts().filterNot { it.resolved }
    }

    private fun updateBase(base: MutableMap<String, String>, path: String, hash: String?) {
        if (hash == null) base.remove(path) else base[path] = hash
    }

    private companion object {
        const val CHUNK_THRESHOLD = 1024 * 1024
        const val CHUNK_SIZE = 256 * 1024
        const val BULK_DELETE_MIN_FILES = 3
        const val BULK_DELETE_PERCENT = 25
        const val LIST_PAGE_SIZE = 500
        const val MAX_LIST_PAGES = 10_000
    }

    private fun friendlyError(error: Throwable): String = when (error) {
        is LanError.HandshakeFailed -> text(R.string.sync_error_code_mismatch)
        is LanError.TimedOut -> text(R.string.sync_error_timeout)
        is LanError.NotConnected, is LanError.PeerUnavailable -> text(R.string.sync_error_unavailable)
        is LanError.VersionMismatch -> text(R.string.sync_error_version_mismatch)
        is LanError.PairingDenied -> text(R.string.sync_error_pairing_denied)
        is LanError.PairingTimedOut -> text(R.string.sync_error_pairing_timeout)
        is LanError.SyncFailed -> text(R.string.sync_error_sync_failed)
        is LanError.EncryptionFailed -> text(R.string.sync_error_encryption)
        is LanError.TruncatedFrame -> text(R.string.sync_error_truncated)
        is LanError.Cancelled -> text(R.string.sync_error_cancelled)
        is LanError.InitialSyncConfirmationRequired -> text(R.string.sync_error_initial_confirmation)
        else -> error.message ?: error.javaClass.simpleName
    }

    private fun recordSyncFailure(message: String, error: Throwable? = null) {
        if (error is LanError.InitialSyncConfirmationRequired) return
        settings.lanSyncMeta = LanSyncMeta(
            at = System.currentTimeMillis(),
            ok = false,
            message = message,
            device = currentPeer?.name,
            summary = null,
            clock = metaStore.ownClock().clocks,
        )
    }


}
