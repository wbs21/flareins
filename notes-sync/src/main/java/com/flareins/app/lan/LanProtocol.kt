package com.flareins.app.lan

import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** LAN protocol shared by the Android client and the desktop Obsidian plugin. */
object LanProtocol {
    const val SERVICE_TYPE = "_flareins._tcp"
    const val VERSION = LanProtocolGenerated.VERSION
    /**
     * Must cover a maximum-size text transfer after JSON escaping and base64
     * expansion. Keep this aligned with the desktop plugin's frame limit.
     */
    const val MAX_FRAME_BYTES = 256 * 1024 * 1024
    const val CAPABILITY_ATTACHMENTS = LanProtocolGenerated.CAPABILITY_ATTACHMENTS
    const val CAPABILITY_BIDIRECTIONAL = LanProtocolGenerated.CAPABILITY_BIDIRECTIONAL
    const val CAPABILITY_DEVICE_CONFIRMATION = LanProtocolGenerated.CAPABILITY_DEVICE_CONFIRMATION
    const val CAPABILITY_HISTORY = LanProtocolGenerated.CAPABILITY_HISTORY
    /** Optional causal metadata exchange; peers without it keep the legacy baseHash flow. */
    const val CAPABILITY_CLOCKS = LanProtocolGenerated.CAPABILITY_CLOCKS
    const val CAPABILITY_AAD = LanProtocolGenerated.CAPABILITY_AAD
    const val CAPABILITY_RENAME = LanProtocolGenerated.CAPABILITY_RENAME
    const val CAPABILITY_CHUNKS = LanProtocolGenerated.CAPABILITY_CHUNKS
    /** Permanent pairing key assigned after the first successful confirmation. */
    const val CAPABILITY_PAIR_KEY = LanProtocolGenerated.CAPABILITY_PAIR_KEY
    /** Frames may carry a key id so a peer can select the right permanent key. */
    const val CAPABILITY_KEY_ID = LanProtocolGenerated.CAPABILITY_KEY_ID
    /** Per-connection nonces and frame counters make captured frames non-replayable. */
    const val CAPABILITY_REPLAY = LanProtocolGenerated.CAPABILITY_REPLAY
    /** Large vault listings can be fetched in bounded pages. */
    const val CAPABILITY_PAGED_LIST = LanProtocolGenerated.CAPABILITY_PAGED_LIST
    /** High bit of the length prefix marks a frame that carries a key id. */
    private const val KID_FLAG = 0x80000000.toInt()
    const val DISCOVERY_PORT = 53319
    const val DISCOVERY_GROUP = "224.0.0.167"

    /** HKDF-SHA256: sync code -> 256-bit session key. No password is ever sent on the wire. */
    fun sessionKey(syncCode: String): ByteArray = hkdfSha256(
        ikm = syncCode.toByteArray(Charsets.UTF_8),
        salt = "flareins-lan-v1".toByteArray(Charsets.UTF_8),
        info = "session-key".toByteArray(Charsets.UTF_8),
        length = 32,
    )

    /** Binds ciphertext to the protocol; used when aad-v1 is negotiated. */
    fun frameContext(): String = listOf("flareins", "frame", VERSION.toString(), "v1").joinToString("\u001f")

    /** Fresh per-connection nonce; sent in hello/helloResponse for replay-v1. */
    fun newNonce(): String {
        val bytes = ByteArray(18)
        java.security.SecureRandom().nextBytes(bytes)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    /** Per-frame AAD for replay-v1: base context + direction + frame counter. */
    fun replayAad(base: String, direction: String, sequence: Long): String =
        "$base\u001f$direction\u001f$sequence"

    /** Stable, short id for a permanent key; lets the peer pick the right key. */
    fun keyId(secret: String): String =
        "p:" + sha256Hex("flareins-key-id|$secret".toByteArray(Charsets.UTF_8)).take(8)

    /** Seal a JSON message into a frame: [4-byte length][optional kid][AES-GCM box]. */
    fun frame(message: Message, key: ByteArray, aad: String? = null, kid: String? = null): ByteArray {
        val payload = message.toJson().toString().toByteArray(Charsets.UTF_8)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"))
        aad?.let { cipher.updateAAD(it.toByteArray(Charsets.UTF_8)) }
        val iv = cipher.iv
        val sealed = cipher.doFinal(payload)
        var box = iv + sealed
        if (kid != null) {
            val kidBytes = kid.toByteArray(Charsets.UTF_8)
            require(kidBytes.isNotEmpty() && kidBytes.size <= 255) { "invalid key id" }
            box = byteArrayOf(kidBytes.size.toByte()) + kidBytes + box
        }
        val length = if (kid != null) box.size or KID_FLAG else box.size
        return byteArrayOf(
            (length ushr 24).toByte(),
            (length ushr 16).toByte(),
            (length ushr 8).toByte(),
            length.toByte(),
        ) + box
    }

    /** Parse one framed message. Returns the message and any leftover bytes. */
    fun decode(
        data: ByteArray,
        key: ByteArray,
        aad: String? = null,
        keyResolver: ((String) -> ByteArray?)? = null,
    ): Pair<Message, ByteArray> {
        if (data.size < 4) throw LanError.TruncatedFrame
        val rawLength = ((data[0].toInt() and 0xff) shl 24) or
            ((data[1].toInt() and 0xff) shl 16) or
            ((data[2].toInt() and 0xff) shl 8) or
            (data[3].toInt() and 0xff)
        val hasKid = rawLength and KID_FLAG != 0
        val length = rawLength and 0x7fffffff
        if (length > MAX_FRAME_BYTES) throw LanError.SyncFailed
        if (data.size < 4 + length) throw LanError.TruncatedFrame
        var box = data.copyOfRange(4, 4 + length)
        val remainder = data.copyOfRange(4 + length, data.size)
        var frameKey = key
        if (hasKid) {
            if (box.isEmpty()) throw LanError.TruncatedFrame
            val kidLength = box[0].toInt() and 0xff
            if (box.size < 1 + kidLength + 28) throw LanError.TruncatedFrame
            val kid = String(box.copyOfRange(1, 1 + kidLength), Charsets.UTF_8)
            frameKey = keyResolver?.invoke(kid) ?: throw LanError.SyncFailed
            box = box.copyOfRange(1 + kidLength, box.size)
        }
        if (box.size < 28) throw LanError.TruncatedFrame

        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        val spec = GCMParameterSpec(128, box.copyOfRange(0, 12))
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(frameKey, "AES"), spec)
        aad?.let { cipher.updateAAD(it.toByteArray(Charsets.UTF_8)) }
        val payload = cipher.doFinal(box.copyOfRange(12, box.size))
        val json = JSONObject(String(payload, Charsets.UTF_8))
        return Message.fromJson(json) to remainder
    }

    /** A fresh permanent credential (48 hex chars) assigned at first pairing. */
    fun newPermanentKey(): String {
        val bytes = ByteArray(24)
        java.security.SecureRandom().nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }

    fun isPermanentKeyValid(value: String): Boolean =
        value.length >= 32 && value.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }

    /** HMAC tag for discovery; never reveals the sync code itself. */
    fun codeTag(syncCode: String): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(sessionKey(syncCode), "HmacSHA256"))
        return mac.doFinal("flareins/pair-tag/v1".toByteArray(Charsets.UTF_8))
            .let { Base64.getEncoder().encodeToString(it) }
    }

    /** Desktop proves it holds the sync code by hashing `challenge || syncCode`. */
    fun challengeResponse(challenge: String, syncCode: String): String {
        val bytes = challenge.toByteArray(Charsets.UTF_8) + syncCode.toByteArray(Charsets.UTF_8)
        return sha256Hex(bytes)
    }

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun hkdfSha256(ikm: ByteArray, salt: ByteArray, info: ByteArray, length: Int): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(salt, "HmacSHA256"))
        val prk = mac.doFinal(ikm)
        mac.init(SecretKeySpec(prk, "HmacSHA256"))

        val output = ByteArrayOutputStream()
        var previous = ByteArray(0)
        var counter = 1
        while (output.size() < length) {
            mac.update(previous)
            mac.update(info)
            mac.update(counter.toByte())
            previous = mac.doFinal()
            output.write(previous)
            counter++
        }
        return output.toByteArray().copyOf(length)
    }
}

data class FileEntry(
    val path: String,
    val hash: String,
    val mtime: Long,
    val binary: Boolean = false,
    /** Causal metadata; null when the peer has no clocks-v1 capability. */
    val vc: VectorClock? = null,
    val state: FileState? = null,
    val updatedBy: String? = null,
    val seq: Long? = null,
) {
    fun toJson() = JSONObject().apply {
        put("path", path)
        put("hash", hash)
        put("mtime", mtime)
        put("binary", binary)
        vc?.let { put("vc", it.toJson()) }
        state?.let { put("state", it.raw) }
        updatedBy?.let { put("updatedBy", it) }
        seq?.let { put("seq", it) }
    }

    companion object {
        fun fromJson(json: JSONObject) = FileEntry(
            json.optString("path"),
            json.optString("hash"),
            json.optLong("mtime"),
            json.optBoolean("binary"),
            json.optJSONObject("vc")?.let { VectorClock.from(it) },
            json.optString("state").takeIf { it.isNotEmpty() }?.let { FileState.from(it) },
            json.optString("updatedBy").takeIf { it.isNotEmpty() },
            json.optLong("seq", -1L).takeIf { it >= 0L },
        )
    }
}

data class HistoryEntry(
    val path: String,
    val id: String,
    val createdAt: Long,
    val size: Long,
    val hash: String,
    val device: String? = null,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("path", path)
        put("id", id)
        put("createdAt", createdAt)
        put("size", size)
        put("hash", hash)
        device?.let { put("device", it) }
    }

    companion object {
        fun fromJson(json: JSONObject) = HistoryEntry(
            path = json.optString("path"),
            id = json.optString("id"),
            createdAt = json.optLong("createdAt"),
            size = json.optLong("size"),
            hash = json.optString("hash"),
            device = json.optString("device").takeIf { it.isNotEmpty() },
        )
    }
}

/** One encrypted snapshot payload pushed to a peer with optional history enabled. */
data class HistorySnapshot(
    val path: String,
    val id: String,
    val createdAt: Long,
    val content: String,
    val hash: String,
    val device: String? = null,
)

/** Typed protocol messages. `hello`/`helloResponse` implement the sync-code handshake. */
sealed class Message {
    data class Hello(
        val version: Int,
        val challenge: String,
        val capabilities: List<String> = emptyList(),
        val nonce: String? = null,
    ) : Message()
    data class HelloResponse(
        val version: Int,
        val challengeResponse: String,
        val capabilities: List<String> = emptyList(),
        val nonce: String? = null,
    ) : Message()
    data object Ping : Message()
    data object Pong : Message()
    data class PairRequest(
        val clientId: String,
        val deviceName: String,
    ) : Message()
    data class PairResult(
        val approved: Boolean,
        val message: String = "",
    ) : Message()
    /** Sent after approval so both sides keep one stable credential across sessions. */
    data class PairKeyOffer(val secret: String) : Message()
    data class PairKeyAck(val ok: Boolean) : Message()
    data object RequestFileList : Message()
    data class RequestFileListPaged(
        val snapshotId: String? = null,
        val cursor: String? = null,
        val limit: Int? = null,
    ) : Message()
    data object RequestHistoryPaths : Message()
    data class HistoryPaths(val paths: List<String>) : Message()
    data class FileList(
        val entries: List<FileEntry>,
        val knowledge: VectorClock? = null,
        val tombstones: List<FileEntry> = emptyList(),
        val snapshotId: String? = null,
        val nextCursor: String? = null,
        val done: Boolean = true,
    ) : Message()
    data class FileRequest(val path: String) : Message()
    data class FileContent(
        val path: String,
        val content: String,
        val hash: String,
        val mtime: Long,
        val encoding: String = "utf8",
        val vc: VectorClock? = null,
    ) : Message()
    data class FileUpload(
        val path: String,
        val content: String,
        val hash: String,
        val mtime: Long,
        val encoding: String = "utf8",
        val baseHash: String? = null,
        val vc: VectorClock? = null,
        val author: String? = null,
    ) : Message()
    data class FileUploadResult(
        val path: String,
        val accepted: Boolean,
        val hash: String?,
        val conflictPath: String?,
        val vc: VectorClock? = null,
    ) : Message()
    data class FileDelete(
        val path: String,
        val baseHash: String,
        val vc: VectorClock? = null,
    ) : Message()
    data class FileDeleteResult(
        val path: String,
        val deleted: Boolean,
        val currentHash: String?,
        val vc: VectorClock? = null,
    ) : Message()
    data class FileRename(
        val from: String,
        val to: String,
        val baseHash: String,
        val mtime: Long,
        val vc: VectorClock? = null,
    ) : Message()
    data class FileRenameResult(
        val from: String,
        val to: String,
        val applied: Boolean,
        val conflictPath: String? = null,
        val currentHash: String? = null,
        val vc: VectorClock? = null,
    ) : Message()
    data class FileChunkStart(
        val path: String,
        val transferId: String,
        val size: Long,
        val total: Int,
        val hash: String,
        val baseHash: String? = null,
        val mtime: Long,
        val encoding: String,
        val vc: VectorClock? = null,
    ) : Message()
    data class FileChunk(
        val transferId: String,
        val index: Int,
        val data: String,
    ) : Message()
    data class FileChunkAck(
        val transferId: String,
        val index: Int,
        val accepted: Boolean,
    ) : Message()
    data class FileChunkEnd(val transferId: String) : Message()
    data class ErrorMessage(val detail: String) : Message()
    data class HistoryRequest(val path: String, val limit: Int = 20) : Message()
    data class HistoryList(val path: String, val entries: List<HistoryEntry>) : Message()
    data class HistoryFetch(val path: String, val id: String) : Message()
    data class HistoryContent(
        val path: String,
        val id: String,
        val createdAt: Long,
        val content: String,
        val hash: String,
        val device: String? = null,
        val sourceId: String? = null,
    ) : Message()
    data class HistoryPush(val snapshots: List<HistorySnapshot>) : Message()
    data class HistoryPushResult(val accepted: Int) : Message()

    fun toJson(): JSONObject = JSONObject().apply {
        when (this@Message) {
            is Hello -> {
                put("type", "hello"); put("version", version); put("challenge", challenge)
                if (capabilities.isNotEmpty()) put("capabilities", JSONArray(capabilities))
                nonce?.let { put("nonce", it) }
            }
            is HelloResponse -> {
                put("type", "helloResponse"); put("version", version)
                put("challengeResponse", challengeResponse)
                if (capabilities.isNotEmpty()) put("capabilities", JSONArray(capabilities))
                nonce?.let { put("nonce", it) }
            }
            Ping -> put("type", "ping")
            Pong -> put("type", "pong")
            is PairRequest -> {
                put("type", "pairRequest"); put("clientId", clientId); put("deviceName", deviceName)
            }
            is PairResult -> {
                put("type", "pairResult"); put("approved", approved)
                if (message.isNotEmpty()) put("message", message)
            }
            is PairKeyOffer -> { put("type", "pairKeyOffer"); put("secret", secret) }
            is PairKeyAck -> { put("type", "pairKeyAck"); put("ok", ok) }
            RequestFileList -> put("type", "requestFileList")
            is RequestFileListPaged -> {
                put("type", "requestFileListPaged")
                snapshotId?.let { put("snapshotId", it) }
                cursor?.let { put("cursor", it) }
                limit?.let { put("limit", it) }
            }
            RequestHistoryPaths -> put("type", "requestHistoryPaths")
            is HistoryPaths -> {
                put("type", "historyPaths")
                put("paths", JSONArray(paths))
            }
            is FileList -> {
                put("type", "fileList")
                put("entries", JSONArray(entries.map { it.toJson() }))
                if (tombstones.isNotEmpty()) put("tombstones", JSONArray(tombstones.map { it.toJson() }))
                knowledge?.let { put("knowledge", it.toJson()) }
                snapshotId?.let { put("snapshotId", it) }
                nextCursor?.let { put("nextCursor", it) }
                if (!done) put("done", false)
            }
            is FileRequest -> { put("type", "fileRequest"); put("path", path) }
            is FileContent -> {
                put("type", "fileContent"); put("path", path); put("content", content)
                put("hash", hash); put("mtime", mtime); put("encoding", encoding)
                vc?.let { put("vc", it.toJson()) }
            }
            is FileUpload -> {
                put("type", "fileUpload"); put("path", path); put("content", content)
                put("hash", hash); put("mtime", mtime); put("encoding", encoding)
                if (baseHash != null) put("baseHash", baseHash)
                vc?.let { put("vc", it.toJson()) }
                author?.let { put("author", it) }
            }
            is FileUploadResult -> {
                put("type", "fileUploadResult"); put("path", path); put("accepted", accepted)
                if (hash != null) put("hash", hash)
                if (conflictPath != null) put("conflictPath", conflictPath)
                vc?.let { put("vc", it.toJson()) }
            }
            is FileDelete -> {
                put("type", "fileDelete"); put("path", path); put("baseHash", baseHash)
                vc?.let { put("vc", it.toJson()) }
            }
            is FileDeleteResult -> {
                put("type", "fileDeleteResult"); put("path", path); put("deleted", deleted)
                if (currentHash != null) put("currentHash", currentHash)
                vc?.let { put("vc", it.toJson()) }
            }
            is FileRename -> {
                put("type", "fileRename"); put("from", from); put("to", to)
                put("baseHash", baseHash); put("mtime", mtime)
                vc?.let { put("vc", it.toJson()) }
            }
            is FileRenameResult -> {
                put("type", "fileRenameResult"); put("from", from); put("to", to)
                put("applied", applied)
                conflictPath?.let { put("conflictPath", it) }
                currentHash?.let { put("currentHash", it) }
                vc?.let { put("vc", it.toJson()) }
            }
            is FileChunkStart -> {
                put("type", "fileChunkStart"); put("path", path); put("transferId", transferId)
                put("size", size); put("total", total); put("hash", hash)
                baseHash?.let { put("baseHash", it) }
                put("mtime", mtime); put("encoding", encoding)
                vc?.let { put("vc", it.toJson()) }
            }
            is FileChunk -> {
                put("type", "fileChunk"); put("transferId", transferId)
                put("index", index); put("data", data)
            }
            is FileChunkAck -> {
                put("type", "fileChunkAck"); put("transferId", transferId)
                put("index", index); put("accepted", accepted)
            }
            is FileChunkEnd -> { put("type", "fileChunkEnd"); put("transferId", transferId) }
            is ErrorMessage -> { put("type", "error"); put("detail", detail) }
            is HistoryRequest -> {
                put("type", "historyRequest"); put("path", path); put("limit", limit)
            }
            is HistoryList -> {
                put("type", "historyList"); put("path", path)
                put("entries", JSONArray(entries.map { it.toJson() }))
            }
            is HistoryFetch -> {
                put("type", "historyFetch"); put("path", path); put("id", id)
            }
            is HistoryContent -> {
                put("type", "historyContent"); put("path", path); put("id", id)
                put("createdAt", createdAt); put("content", content); put("hash", hash)
                device?.let { put("device", it) }
                sourceId?.let { put("sourceId", it) }
            }
            is HistoryPush -> {
                put("type", "historyPush")
                put(
                    "snapshots",
                    JSONArray(snapshots.map { snapshot ->
                        JSONObject().apply {
                            put("path", snapshot.path); put("id", snapshot.id)
                            put("createdAt", snapshot.createdAt); put("content", snapshot.content)
                            put("hash", snapshot.hash)
                            snapshot.device?.let { put("device", it) }
                        }
                    }),
                )
            }
            is HistoryPushResult -> {
                put("type", "historyPushResult"); put("accepted", accepted)
            }
        }
    }

    companion object {
        fun fromJson(json: JSONObject): Message = when (json.optString("type")) {
            "hello" -> Hello(
                json.optInt("version"),
                json.optString("challenge"),
                (json.optJSONArray("capabilities") ?: JSONArray()).let { array ->
                    (0 until array.length()).map { array.optString(it) }.filter { it.isNotEmpty() }
                },
                json.optString("nonce").takeIf { it.isNotEmpty() },
            )
            "helloResponse" -> HelloResponse(
                json.optInt("version"),
                json.optString("challengeResponse"),
                (json.optJSONArray("capabilities") ?: JSONArray()).let { array ->
                    (0 until array.length()).map { array.optString(it) }.filter { it.isNotEmpty() }
                },
                json.optString("nonce").takeIf { it.isNotEmpty() },
            )
            "ping" -> Ping
            "pong" -> Pong
            "pairRequest" -> PairRequest(
                json.optString("clientId"),
                json.optString("deviceName"),
            )
            "pairResult" -> PairResult(
                json.optBoolean("approved"),
                json.optString("message"),
            )
            "pairKeyOffer" -> PairKeyOffer(json.optString("secret"))
            "pairKeyAck" -> PairKeyAck(json.optBoolean("ok"))
            "requestFileList" -> RequestFileList
            "requestFileListPaged" -> RequestFileListPaged(
                json.optString("snapshotId").takeIf { it.isNotEmpty() },
                json.optString("cursor").takeIf { it.isNotEmpty() },
                if (json.has("limit")) json.optInt("limit") else null,
            )
            "requestHistoryPaths" -> RequestHistoryPaths
            "historyPaths" -> HistoryPaths(
                (json.optJSONArray("paths") ?: JSONArray()).let { array ->
                    (0 until array.length()).map { array.optString(it) }.filter { it.isNotEmpty() }
                },
            )
            "fileList" -> FileList(
                (json.optJSONArray("entries") ?: JSONArray()).let { array ->
                    (0 until array.length()).map { FileEntry.fromJson(array.getJSONObject(it)) }
                },
                json.optJSONObject("knowledge")?.let { VectorClock.from(it) },
                (json.optJSONArray("tombstones") ?: JSONArray()).let { array ->
                    (0 until array.length()).map { FileEntry.fromJson(array.getJSONObject(it)) }
                },
                json.optString("snapshotId").takeIf { it.isNotEmpty() },
                json.optString("nextCursor").takeIf { it.isNotEmpty() },
                if (json.has("done")) json.optBoolean("done") else true,
            )
            "fileRequest" -> FileRequest(json.optString("path"))
            "fileContent" -> FileContent(
                json.optString("path"), json.optString("content"),
                json.optString("hash"), json.optLong("mtime"),
                json.optString("encoding", "utf8"),
                json.optJSONObject("vc")?.let { VectorClock.from(it) },
            )
            "fileUpload" -> FileUpload(
                path = json.optString("path"),
                content = json.optString("content"),
                hash = json.optString("hash"),
                mtime = json.optLong("mtime"),
                encoding = json.optString("encoding", "utf8"),
                baseHash = json.optString("baseHash").takeIf { it.isNotEmpty() },
                vc = json.optJSONObject("vc")?.let { VectorClock.from(it) },
                author = json.optString("author").takeIf { it.isNotEmpty() },
            )
            "fileUploadResult" -> FileUploadResult(
                path = json.optString("path"),
                accepted = json.optBoolean("accepted"),
                hash = json.optString("hash").takeIf { it.isNotEmpty() },
                conflictPath = json.optString("conflictPath").takeIf { it.isNotEmpty() },
                vc = json.optJSONObject("vc")?.let { VectorClock.from(it) },
            )
            "fileDelete" -> FileDelete(
                json.optString("path"), json.optString("baseHash"),
                json.optJSONObject("vc")?.let { VectorClock.from(it) },
            )
            "fileDeleteResult" -> FileDeleteResult(
                path = json.optString("path"),
                deleted = json.optBoolean("deleted"),
                currentHash = json.optString("currentHash").takeIf { it.isNotEmpty() },
                vc = json.optJSONObject("vc")?.let { VectorClock.from(it) },
            )
            "fileRename" -> FileRename(
                json.optString("from"), json.optString("to"), json.optString("baseHash"),
                json.optLong("mtime"), json.optJSONObject("vc")?.let { VectorClock.from(it) },
            )
            "fileRenameResult" -> FileRenameResult(
                json.optString("from"), json.optString("to"), json.optBoolean("applied"),
                json.optString("conflictPath").takeIf { it.isNotEmpty() },
                json.optString("currentHash").takeIf { it.isNotEmpty() },
                json.optJSONObject("vc")?.let { VectorClock.from(it) },
            )
            "fileChunkStart" -> FileChunkStart(
                json.optString("path"), json.optString("transferId"), json.optLong("size"),
                json.optInt("total"), json.optString("hash"),
                json.optString("baseHash").takeIf { it.isNotEmpty() },
                json.optLong("mtime"), json.optString("encoding", "utf8"),
                json.optJSONObject("vc")?.let { VectorClock.from(it) },
            )
            "fileChunk" -> FileChunk(
                json.optString("transferId"), json.optInt("index"), json.optString("data"),
            )
            "fileChunkAck" -> FileChunkAck(
                json.optString("transferId"), json.optInt("index"), json.optBoolean("accepted"),
            )
            "fileChunkEnd" -> FileChunkEnd(json.optString("transferId"))
            "error" -> ErrorMessage(json.optString("detail"))
            "historyRequest" -> HistoryRequest(
                json.optString("path"),
                json.optInt("limit", 20).coerceIn(1, 20),
            )
            "historyList" -> HistoryList(
                json.optString("path"),
                (json.optJSONArray("entries") ?: JSONArray()).let { array ->
                    (0 until array.length()).map { HistoryEntry.fromJson(array.getJSONObject(it)) }
                },
            )
            "historyFetch" -> HistoryFetch(json.optString("path"), json.optString("id"))
            "historyContent" -> HistoryContent(
                path = json.optString("path"),
                id = json.optString("id"),
                createdAt = json.optLong("createdAt"),
                content = json.optString("content"),
                hash = json.optString("hash"),
                device = json.optString("device").takeIf { it.isNotEmpty() },
                sourceId = json.optString("sourceId").takeIf { it.isNotEmpty() },
            )
            "historyPush" -> HistoryPush(
                (json.optJSONArray("snapshots") ?: JSONArray()).let { array ->
                    (0 until array.length()).map { item ->
                        val jsonItem = array.getJSONObject(item)
                        HistorySnapshot(
                            path = jsonItem.optString("path"),
                            id = jsonItem.optString("id"),
                            createdAt = jsonItem.optLong("createdAt"),
                            content = jsonItem.optString("content"),
                            hash = jsonItem.optString("hash"),
                            device = jsonItem.optString("device").takeIf { it.isNotEmpty() },
                        )
                    }
                },
            )
            "historyPushResult" -> HistoryPushResult(json.optInt("accepted"))
            else -> throw LanError.HandshakeFailed
        }
    }
}

sealed class LanError(message: String) : Exception(message) {
    data object EncryptionFailed : LanError("Encryption failed")
    data object TruncatedFrame : LanError("Truncated frame")
    data object NotConnected : LanError("Not connected")
    data object PeerUnavailable : LanError("Companion unavailable")
    data object HandshakeFailed : LanError("Sync code mismatch")
    data object VersionMismatch : LanError("Protocol version mismatch")
    data object SyncFailed : LanError("Sync failed")
    data object PairingDenied : LanError("Device pairing was declined")
    data object PairingTimedOut : LanError("Waiting for device confirmation timed out")
    data object TimedOut : LanError("Timed out")
    data object Cancelled : LanError("Cancelled")
    data object InitialSyncConfirmationRequired : LanError("Initial sync needs confirmation")
}
