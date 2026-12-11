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
import com.flareins.engine.VaultWriteLock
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
    private val vaultGate: VaultWriteLock = VaultWriteLock.NONE,
    private val persistenceScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val recordMerger: RecordMerger? = null,
    /**
     * Called after a pass commits, outside [vaultGate]. The app uses this to
     * refresh derived state (Room task index, reminders, widgets, search)
     * for files the peer changed, instead of every writer knowing about them.
     */
    private val onVaultSynced: (SyncSummary) -> Unit = {},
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
    private val syncTransaction by lazy {
        SyncTransaction(
            journal = File(files.stateRoot(), "sync-transaction.json"),
            metaStore = metaStore,
            state = state,
            recordBase = recordBase,
        )
    }
    private val syncGc by lazy {
        SyncGc(
            settings = settings,
            state = state,
            metaStore = metaStore,
            verifier = verifier,
            recordMerger = recordMerger,
            onDelayed = {
                _status.value = _status.value + text(R.string.sync_status_gc_delayed)
            },
            onSkipped = { count ->
                _status.value = _status.value + text(R.string.sync_status_gc_skipped, count)
            },
            audit = { detail -> audit("gc", "gc", detail = detail) },
        )
    }
    private val recordSyncEngine by lazy {
        RecordSyncEngine(
            engineProvider = engineProvider,
            files = files,
            metaStore = metaStore,
            recordBase = recordBase,
            recordMerger = recordMerger,
            uploadRecord = { conn, entry, vc ->
                try {
                    uploadOrChunk(conn, entry, null, vc = vc) == null
                } catch (_: Exception) {
                    false
                }
            },
            download = { conn, entry, preserve -> download(conn, entry, preserve) },
            deleteLocal = { path, base -> deleteLocal(path, base) },
            deleteRemote = { conn, path, baseHash, base, vc ->
                deleteRemote(conn, path, baseHash, base, vc)
            },
        )
    }
    private val fileSync by lazy {
        FileSyncEngine(
            engineProvider = engineProvider,
            settings = settings,
            files = files,
            state = state,
            metaStore = metaStore,
            recordBase = recordBase,
            recordMerger = recordMerger,
            recordSyncEngine = recordSyncEngine,
            transfer = fileTransfer,
            auditSink = { path, op, source, vc, hash, detail ->
                audit(path, op, source, vc, hash, detail)
            },
            onConflictsChanged = { updateActiveConflictState() },
            onProgress = { index, total ->
                _status.value = text(R.string.sync_status_syncing, index, total)
            },
        )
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
    private val fileTransfer by lazy {
        FileTransfer(
            engineProvider = engineProvider,
            files = files,
            state = state,
            metaStore = metaStore,
            settings = settings,
            connectionProvider = { connection },
            audit = { path, op, source, vc, hash, detail ->
                audit(path, op, source, vc, hash, detail)
            },
            onConflictsChanged = { updateActiveConflictState() },
        )
    }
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

    private suspend fun syncUnlocked(): SyncSummary {
        val summary = vaultGate.withLock {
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
        // Journaled transaction: recover a crashed pass, then snapshot the
        // three state stores so any failure rolls all of them back together.
        val transaction = syncTransaction.begin()
        val summary = try {
            when {
                clockAware -> syncClockAware(conn, response)
                conn.serverCapabilities.contains(LanProtocol.CAPABILITY_BIDIRECTIONAL) ->
                    syncBidirectional(conn, response.entries)
                else -> syncPullOnly(conn, response.entries)
            }.also { syncTransaction.commit(transaction) }
        } catch (error: Throwable) {
            syncTransaction.rollback(transaction)
            throw error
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
        syncGc.runIfDue()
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
        onVaultSynced(summary)
        return summary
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
        fileSync.syncClockAware(conn, list)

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
    ): SyncConflictRecord? = fileTransfer.uploadOrChunk(conn, entry, baseHash, vc, base)

    private fun applyRemoteRename(message: Message.FileRename) = fileTransfer.applyRemoteRename(message)

    private suspend fun syncBidirectional(
        conn: LanConnection,
        remoteEntries: List<FileEntry>,
    ): SyncSummary = fileSync.syncBidirectional(conn, remoteEntries)

    private suspend fun syncPullOnly(
        conn: LanConnection,
        remoteEntries: List<FileEntry>,
    ): SyncSummary = fileSync.syncPullOnly(conn, remoteEntries)

    private suspend fun upload(
        conn: LanConnection,
        entry: LocalEntry,
        baseHash: String?,
        base: MutableMap<String, String>,
        vc: VectorClock? = null,
    ): SyncConflictRecord? = fileTransfer.upload(conn, entry, baseHash, base, vc)

    private suspend fun download(
        conn: LanConnection,
        entry: FileEntry,
        preserveLocalConflict: Boolean = false,
    ) = fileTransfer.download(conn, entry, preserveLocalConflict)

    private suspend fun deleteRemote(
        conn: LanConnection,
        path: String,
        baseHash: String,
        base: MutableMap<String, String>,
        vc: VectorClock? = null,
    ): Boolean = fileTransfer.deleteRemote(conn, path, baseHash, base, vc)

    private fun deleteLocal(path: String, base: MutableMap<String, String>) =
        fileTransfer.deleteLocal(path, base)

    private fun preserveLocalConflict(entry: LocalEntry, conflictPath: String) =
        fileTransfer.preserveLocalConflict(entry, conflictPath)

    private suspend fun preserveRemoteConflict(
        conn: LanConnection,
        remote: FileEntry,
        now: Long,
    ): String? = fileTransfer.preserveRemoteConflict(conn, remote, now)

    suspend fun fetchConflictContent(path: String, expectedHash: String?): ByteArray? =
        fileTransfer.fetchConflictContent(path, expectedHash)

    /** Human-readable snapshot for support: status, causal state, conflicts and the audit tail. */
    fun diagnostics(): String {
        val meta = settings.lanSyncMeta
        val stateNow = state.loadConflicts()
        val audit = auditStore.load().takeLast(200)
        return buildString {
            appendLine("FlareIns sync diagnostics")
            appendLine("at=${System.currentTimeMillis()}")
            appendLine("status=${_status.value}")
            appendLine("connected=${_connected.value}")
            appendLine("peer=${currentPeer?.name.orEmpty()}")
            appendLine("lastOk=${meta.ok} lastAt=${meta.at} message=${meta.message}")
            appendLine("conflicts=${stateNow.count { !it.resolved }} unresolved / ${stateNow.size} total")
            stateNow.filterNot { it.resolved }.forEach { conflict ->
                appendLine("conflict ${conflict.path} <- ${conflict.conflictPath.orEmpty()} (${conflict.kind})")
            }
            appendLine("audit=${audit.size} recent")
            audit.forEach { record ->
                appendLine(
                    "${record.at} ${record.op} ${record.path} by=${record.source}" +
                        (record.detail?.let { " detail=$it" } ?: ""),
                )
            }
        }
    }

    private fun preserveDeleteConflict(path: String, entry: LocalEntry?, now: Long): String? =
        fileTransfer.preserveDeleteConflict(path, entry, now)

    private fun recordConflict(
        path: String,
        conflictPath: String?,
        kind: String,
        localHash: String?,
        remoteHash: String?,
        localState: FileState? = null,
        remoteState: FileState? = null,
        conflictType: ConflictType? = null,
    ) = fileTransfer.recordConflict(
        path,
        conflictPath,
        kind,
        localHash,
        remoteHash,
        localState,
        remoteState,
        conflictType,
    )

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

    private fun updateActiveConflictState() {
        // Resolved records stay in the store as an audit trail but must not keep
        // showing up as actionable conflicts in Settings.
        _conflicts.value = state.loadConflicts().filterNot { it.resolved }
    }

    private companion object {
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
