package com.flareins.app.lan

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.completeWith
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.DataInputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue

/** One encrypted TCP connection to the desktop plugin. Request/response framing. */
class LanConnection(
    private val host: String,
    private val port: Int,
    syncCode: String,
    private val clientId: String,
    private val deviceName: String,
    private val onDisconnected: ((Throwable) -> Unit)? = null,
    private val onPairingPending: (() -> Unit)? = null,
    private val requestDeviceConfirmation: Boolean = true,
    private val historySyncEnabled: Boolean = false,
    private val permanentKey: String? = null,
) {
    private val key = LanProtocol.sessionKey(syncCode)
    private val permanentKeyBytes = permanentKey?.let(LanProtocol::sessionKey)
    private val permanentKid = permanentKey?.let(LanProtocol::keyId)
    private val syncCode = syncCode
    /** A paired device uses its permanent key from the very first frame. */
    @Volatile private var useKeyId = permanentKey != null
    private val socket = Socket()
    private val outputStream = lazy { socket.getOutputStream() }
    private val pending = ConcurrentLinkedQueue<kotlinx.coroutines.CompletableDeferred<Message>>()
    private val receiveScope = CoroutineScope(Dispatchers.IO + Job())
    private val requestMutex = Mutex()
    @Volatile private var failure: Throwable? = null
    @Volatile private var aadEnabled = false
    @Volatile private var replayBaseAad: String? = null
    private var sendSequence = 0L
    private var receiveSequence = 0L
    /** Server-initiated messages (e.g. rename pushes) are delivered here. */
    var onPush: ((Message) -> Unit)? = null
    @Volatile var serverCapabilities: Set<String> = emptySet()
        private set
    /** True when this connection completed a fresh device approval. */
    @Volatile var pairingApproved: Boolean = false
        private set

    /** Opens the connection and performs the sync-code challenge/response handshake. */
    suspend fun open(timeoutMs: Long = 5000) = withContext(Dispatchers.IO) {
        try {
            LanLog.i("LanConnection", "connecting to $host:$port timeout=${timeoutMs}ms")
            withTimeout(timeoutMs) {
                socket.connect(InetSocketAddress(host, port), timeoutMs.toInt())
            }
            LanLog.i("LanConnection", "tcp connected to $host:$port")
            startReceiving()
            withTimeout(timeoutMs) { handshake() }
            if (
                requestDeviceConfirmation &&
                serverCapabilities.contains(LanProtocol.CAPABILITY_DEVICE_CONFIRMATION)
            ) {
                onPairingPending?.invoke()
                LanLog.i("LanConnection", "requesting device confirmation from $host:$port")
                val pairing = try {
                    withTimeout(60_000) {
                        request(Message.PairRequest(clientId, deviceName))
                    }
                } catch (_: TimeoutCancellationException) {
                    LanLog.w("LanConnection", "device confirmation timed out")
                    throw LanError.PairingTimedOut
                }
                if (pairing !is Message.PairResult || !pairing.approved) {
                    LanLog.w("LanConnection", "device confirmation denied: $pairing")
                    throw LanError.PairingDenied
                }
                LanLog.i("LanConnection", "device confirmation approved")
                pairingApproved = true
            }
            startHeartbeat()
        } catch (error: Exception) {
            LanLog.e("LanConnection", "open failed for $host:$port", error)
            close()
            throw when (error) {
                is LanError.NotConnected -> LanError.HandshakeFailed
                is LanError -> error
                is TimeoutCancellationException -> LanError.TimedOut
                is java.io.IOException -> LanError.PeerUnavailable
                else -> error
            }
        }
    }

    /**
     * Registers the permanent pairing key on an already-approved, encrypted
     * session. Older desktops ignore the capability, so this stays optional.
     */
    suspend fun establishPermanentKey(secret: String): Boolean {
        if (!serverCapabilities.contains(LanProtocol.CAPABILITY_PAIR_KEY)) return false
        if (!LanProtocol.isPermanentKeyValid(secret)) return false
        val reply = runCatching { request(Message.PairKeyOffer(secret)) }.getOrNull()
        return reply is Message.PairKeyAck && reply.ok
    }

    /** Sends one message and waits for the next framed reply. */
    suspend fun request(message: Message, timeoutMs: Long = 10_000): Message =
        requestMutex.withLock {
            withContext(Dispatchers.IO) {
                failure?.let { throw it }
                val frame = LanProtocol.frame(
                    message,
                    if (useKeyId && permanentKeyBytes != null) permanentKeyBytes else key,
                    replayBaseAad?.let { LanProtocol.replayAad(it, "c2s", sendSequence++) }
                        ?: if (aadEnabled) LanProtocol.frameContext() else null,
                    if (useKeyId) permanentKid else null,
                )
                val deferred = kotlinx.coroutines.CompletableDeferred<Message>()
                pending.add(deferred)
                try {
                    outputStream.value.write(frame)
                    outputStream.value.flush()
                    withTimeout(timeoutMs) { deferred.await() }
                } catch (error: TimeoutCancellationException) {
                    // A late reply must never satisfy a later request: drop this connection.
                    fail(LanError.TimedOut)
                    throw error
                } finally {
                    pending.remove(deferred)
                }
            }
        }

    fun close() {
        receiveScope.cancel()
        while (true) {
            val waiter = pending.poll() ?: break
            waiter.completeWith(Result.failure(LanError.NotConnected))
        }
        try { socket.close() } catch (_: Exception) {}
    }

    private suspend fun handshake() {
        val challenge = UUID.randomUUID().toString()
        val clientNonce = LanProtocol.newNonce()
        val reply = request(
            Message.Hello(
                LanProtocol.VERSION,
                challenge,
                buildList {
                    add(LanProtocol.CAPABILITY_ATTACHMENTS)
                    add(LanProtocol.CAPABILITY_BIDIRECTIONAL)
                    add(LanProtocol.CAPABILITY_DEVICE_CONFIRMATION)
                    if (historySyncEnabled) add(LanProtocol.CAPABILITY_HISTORY)
                    add(LanProtocol.CAPABILITY_CLOCKS)
                    add(LanProtocol.CAPABILITY_AAD)
                    add(LanProtocol.CAPABILITY_RENAME)
                    add(LanProtocol.CAPABILITY_CHUNKS)
                    add(LanProtocol.CAPABILITY_PAIR_KEY)
                    add(LanProtocol.CAPABILITY_PAGED_LIST)
                    add(LanProtocol.CAPABILITY_REPLAY)
                    if (permanentKey != null) add(LanProtocol.CAPABILITY_KEY_ID)
                },
                clientNonce,
            )
        )
        if (reply !is Message.HelloResponse) throw LanError.HandshakeFailed
        if (reply.version != LanProtocol.VERSION) throw LanError.VersionMismatch
        val handshakeSecret = permanentKey ?: syncCode
        if (reply.challengeResponse != LanProtocol.challengeResponse(challenge, handshakeSecret)) {
            LanLog.w("LanConnection", "hello challenge mismatch for $host:$port")
            throw LanError.HandshakeFailed
        }
        serverCapabilities = reply.capabilities.toSet()
        LanLog.i("LanConnection", "hello ok $host:$port caps=${reply.capabilities}")
        aadEnabled = serverCapabilities.contains(LanProtocol.CAPABILITY_AAD)
        if (serverCapabilities.contains(LanProtocol.CAPABILITY_REPLAY) && reply.nonce != null) {
            replayBaseAad = "${LanProtocol.frameContext()}\u001f$clientNonce\u001f${reply.nonce}"
            aadEnabled = true
        }
    }

    private fun startHeartbeat() {
        receiveScope.launch {
            while (isActive) {
                delay(20_000)
                try {
                    if (request(Message.Ping, timeoutMs = 5_000) !is Message.Pong) {
                        throw LanError.NotConnected
                    }
                } catch (error: Exception) {
                    fail(error)
                    return@launch
                }
            }
        }
    }

    private fun startReceiving() {
        receiveScope.launch {
            try {
                val input = DataInputStream(socket.getInputStream())
                while (isActive) {
                    val rawLength = input.readInt()
                    val length = rawLength and 0x7fffffff
                    if (length <= 0 || length > LanProtocol.MAX_FRAME_BYTES) {
                        throw LanError.SyncFailed
                    }
                    val header = byteArrayOf(
                        (rawLength ushr 24).toByte(),
                        (rawLength ushr 16).toByte(),
                        (rawLength ushr 8).toByte(),
                        rawLength.toByte(),
                    )
                    val box = ByteArray(length)
                    input.readFully(box)
                    val replayAad = replayBaseAad
                    val aad = if (replayAad != null) {
                        LanProtocol.replayAad(replayAad, "s2c", receiveSequence)
                    } else if (aadEnabled) {
                        LanProtocol.frameContext()
                    } else {
                        null
                    }
                    val parsed = LanProtocol.decode(
                        header + box,
                        key,
                        aad,
                    ) { kid -> if (kid == permanentKid) permanentKeyBytes else null }
                    if (replayAad != null) receiveSequence++
                    val waiter = pending.poll()
                    if (waiter != null) waiter.completeWith(Result.success(parsed.first))
                    else onPush?.invoke(parsed.first)
                }
            } catch (e: java.util.concurrent.CancellationException) {
                // expected on close
            } catch (e: Exception) {
                fail(e)
            }
        }
    }

    private fun fail(error: Throwable) {
        val firstFailure = failure == null
        if (firstFailure) failure = error
        while (true) {
            val waiter = pending.poll() ?: break
            waiter.completeWith(Result.failure(error))
        }
        try { socket.close() } catch (_: Exception) {}
        if (firstFailure) onDisconnected?.invoke(error)
    }
}
