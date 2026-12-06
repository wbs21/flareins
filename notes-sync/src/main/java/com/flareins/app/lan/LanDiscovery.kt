package com.flareins.app.lan

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import org.json.JSONArray
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.MulticastSocket
import java.net.SocketTimeoutException

/** Discovers desktop companions over Bonjour/mDNS (Android NSD). */
class LanDiscovery(
    context: Context,
    private val blockedNames: () -> Set<String> = { emptySet() },
    /** HMAC tags we accept; peers advertising only other tags are hidden. */
    private val localCodeTags: () -> Set<String> = { emptySet() },
) {
    data class Peer(val name: String, val host: String, val port: Int)
    private data class TrackedPeer(val peer: Peer, val expiresAt: Long)

    private val manager = context.applicationContext.getSystemService(Context.NSD_SERVICE) as NsdManager
    private val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
    private var discoveryListener: NsdManager.DiscoveryListener? = null
    private val discovered = mutableMapOf<String, TrackedPeer>()
    @Volatile private var running = false
    @Volatile private var nsdFailures = 0
    @Volatile private var runId = 0L
    private var udpThread: Thread? = null
    private var multicastSocket: MulticastSocket? = null
    private var multicastLock: WifiManager.MulticastLock? = null
    private val suppressedUntil = mutableMapOf<String, Long>()

    var onPeers: ((List<Peer>) -> Unit)? = null

    fun start() {
        if (running) return
        stop()
        synchronized(discovered) { discovered.clear() }
        val currentRun = ++runId
        running = true
        startNsdDiscovery()
        startUdpDiscovery(currentRun)
    }

    private fun startNsdDiscovery() {
        val currentRun = runId
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) {
                nsdFailures = 0
            }

            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                android.util.Log.w("FlareInsLan", "NSD discovery start failed: $errorCode")
                discoveryListener = null
                if (running && nsdFailures++ < 3) {
                    android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                        if (running) startNsdDiscovery()
                    }, 1000L * nsdFailures)
                }
            }

            override fun onDiscoveryStopped(serviceType: String) {}

            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}

            override fun onServiceFound(service: NsdServiceInfo) {
                if (!running || runId != currentRun) return
                manager.resolveService(service, object : NsdManager.ResolveListener {
                    override fun onResolveFailed(service: NsdServiceInfo, errorCode: Int) {}
                    override fun onServiceResolved(service: NsdServiceInfo) {
                        if (!running || runId != currentRun) return
                        val host = service.host?.hostAddress ?: return
                        // A desktop advertising a tag for another sync code is not a
                        // candidate. Peers without a tag keep the legacy behaviour.
                        val expected = localCodeTags()
                        if (expected.isNotEmpty()) {
                            @Suppress("DEPRECATION")
                            val offered = runCatching { service.attributes["c"] }
                                .getOrNull()
                                ?.let { String(it, Charsets.UTF_8) }
                                ?.split(',')
                                ?.map { it.trim() }
                            if (offered != null && expected.none { it in offered }) return
                        }
                        val peer = Peer(service.serviceName, host, service.port)
                        synchronized(discovered) { acceptPeer(peer.name, peer) }
                    }
                })
            }

            override fun onServiceLost(service: NsdServiceInfo) {
                synchronized(discovered) {
                    discovered.entries.removeAll { (key, tracked) ->
                        key == service.serviceName || tracked.peer.name == service.serviceName
                    }
                    publish()
                }
            }
        }
        discoveryListener = listener
        try {
            manager.discoverServices(LanProtocol.SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
        } catch (_: Exception) {
            discoveryListener = null
        }
    }

    fun stop() {
        running = false
        runId++
        discoveryListener?.let { listener ->
            discoveryListener = null
            try { manager.stopServiceDiscovery(listener) } catch (_: Exception) {}
        }
        try { multicastSocket?.close() } catch (_: Exception) {}
        multicastSocket = null
        udpThread?.interrupt()
        udpThread = null
        multicastLock?.let { lock ->
            try { if (lock.isHeld) lock.release() } catch (_: Exception) {}
        }
        multicastLock = null
    }

    fun forgetPeer(peer: Peer) {
        synchronized(discovered) {
            suppressedUntil[endpoint(peer)] = System.currentTimeMillis() + PEER_SUPPRESSION_MS
            discovered.entries.removeAll { (_, tracked) ->
                endpoint(tracked.peer) == endpoint(peer)
            }
            publish()
        }
    }

    fun clearSuppressions() {
        synchronized(discovered) {
            suppressedUntil.clear()
            discovered.clear()
            publish()
        }
    }

    private fun acceptPeer(key: String, peer: Peer) {
        if (peer.name in blockedNames()) return
        val now = System.currentTimeMillis()
        if ((suppressedUntil[endpoint(peer)] ?: 0L) > now) return
        discovered[key] = TrackedPeer(peer, expiresAt = now + PEER_TTL_MS)
        publish()
    }

    private fun publish() {
        val now = System.currentTimeMillis()
        suppressedUntil.entries.removeAll { it.value <= now }
        discovered.entries.removeAll { (_, tracked) ->
            tracked.expiresAt <= now
        }
        val snapshot = discovered.values
            .map { it.peer }
            .distinctBy { "${it.host}:${it.port}" }
            .sortedBy { it.name.lowercase() }
        onPeers?.invoke(snapshot)
    }

    private fun startUdpDiscovery(currentRun: Long) {
        try {
            val lock = wifiManager.createMulticastLock("FlareInsDiscovery").apply {
                setReferenceCounted(false)
                acquire()
            }
            multicastLock = lock
            val socket = MulticastSocket(null).apply {
                reuseAddress = true
                bind(InetSocketAddress(LanProtocol.DISCOVERY_PORT))
                soTimeout = 1500
                try {
                    joinGroup(InetAddress.getByName(LanProtocol.DISCOVERY_GROUP))
                } catch (_: Exception) {
                }
            }
            multicastSocket = socket
            udpThread = Thread({ receiveDiscovery(socket, currentRun) }, "FlareIns-UDP-Discovery").apply {
                isDaemon = true
                start()
            }
        } catch (_: Exception) {
            multicastLock?.let { if (it.isHeld) it.release() }
            multicastLock = null
        }
    }

    private fun receiveDiscovery(socket: MulticastSocket, currentRun: Long) {
        val probe = """{"app":"flareins","type":"discover","version":1}"""
            .toByteArray(Charsets.UTF_8)
        val group = runCatching { InetAddress.getByName(LanProtocol.DISCOVERY_GROUP) }.getOrNull()
        val buffer = ByteArray(4096)
        while (running && runId == currentRun && !socket.isClosed) {
            try {
                group?.let {
                    socket.send(DatagramPacket(probe, probe.size, it, LanProtocol.DISCOVERY_PORT))
                }
                try {
                    socket.send(
                        DatagramPacket(
                            probe,
                            probe.size,
                            InetAddress.getByName("255.255.255.255"),
                            LanProtocol.DISCOVERY_PORT,
                        )
                    )
                } catch (_: Exception) {
                }
                val packet = DatagramPacket(buffer, buffer.size)
                socket.receive(packet)
                parsePeer(
                    String(packet.data, packet.offset, packet.length, Charsets.UTF_8),
                    packet.address.hostAddress ?: continue,
                    localCodeTags(),
                )?.let { peer ->
                    synchronized(discovered) {
                        acceptPeer("udp:${endpoint(peer)}", peer)
                    }
                }
            } catch (_: SocketTimeoutException) {
                synchronized(discovered) { publish() }
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                return
            } catch (_: Exception) {
                if (running && runId == currentRun) {
                    try {
                        Thread.sleep(250)
                    } catch (_: InterruptedException) {
                        Thread.currentThread().interrupt()
                        return
                    }
                }
            }
        }
    }

    companion object {
        private const val PEER_TTL_MS = 8_000L
        private const val PEER_SUPPRESSION_MS = 15_000L

        private fun endpoint(peer: Peer) = "${peer.host}:${peer.port}"

        fun parsePeer(
            payload: String,
            host: String,
            expectedCodeTags: Set<String> = emptySet(),
        ): Peer? {
            return try {
                val json = JSONObject(payload)
                if (
                    json.optString("app") != "flareins" ||
                    json.optString("type") != "device" ||
                    json.optInt("version") != LanProtocol.VERSION
                ) {
                    null
                } else {
                    val offeredTags = (json.optJSONArray("codeTags") ?: JSONArray()).let { array ->
                        (0 until array.length()).map { array.optString(it) }.filter { it.isNotEmpty() }
                    }.ifEmpty {
                        json.optString("codeTag").takeIf { it.isNotEmpty() }?.let { listOf(it) } ?: emptyList()
                    }
                    if (expectedCodeTags.isNotEmpty() && offeredTags.isNotEmpty() &&
                        expectedCodeTags.none { it in offeredTags }
                    ) {
                        null
                    } else {
                        val name = json.optString("name").trim()
                        val port = json.optInt("port")
                        if (name.isEmpty() || port !in 1..65535) null else Peer(name, host, port)
                    }
                }
            } catch (_: Exception) {
                null
            }
        }
    }
}
