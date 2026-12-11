package com.flareins.app.lan

import com.flareins.app.data.NotesSyncSettings
import com.flareins.app.data.SyncMetaStore
import com.flareins.engine.Engine
import com.flareins.engine.VaultPathPolicy
import java.io.ByteArrayInputStream
import java.util.Base64
import java.util.UUID

/**
 * File-level transport: uploads, chunking, downloads, deletes and conflict
 * copies. Kept separate from scheduling and record-aware decisions.
 */
class FileTransfer(
    private val engineProvider: () -> Engine,
    private val files: LanFileOps,
    private val state: LanSyncState,
    private val metaStore: SyncMetaStore,
    private val settings: NotesSyncSettings,
    private val connectionProvider: () -> LanConnection?,
    private val audit: (String, String, String, VectorClock?, String?, String?) -> Unit,
    private val onConflictsChanged: () -> Unit,
) {
    private val engine: Engine get() = engineProvider()

    suspend fun uploadOrChunk(
        conn: LanConnection,
        entry: LanFileOps.Entry,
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
            if (ack !is Message.FileChunkAck || !ack.accepted) throw LanError.SyncFailed
        }
        val response = conn.request(Message.FileChunkEnd(transferId), timeoutMs = 30_000)
        return handleUploadResponse(conn, entry, response, effectiveBase)
    }

    fun applyRemoteRename(message: Message.FileRename) {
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
        audit(message.to, "rename", "peer", clock, hash, null)
    }

    suspend fun upload(
        conn: LanConnection,
        entry: LanFileOps.Entry,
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
        entry: LanFileOps.Entry,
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
        onConflictsChanged()
        return conflict
    }

    suspend fun download(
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
                onConflictsChanged()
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
                onConflictsChanged()
            }
            if (engine.vault.exists(entry.path)) {
                engine.updateNote(entry.path, response.content)
            } else {
                engine.createNote(entry.path, response.content)
            }
        }
    }

    suspend fun deleteRemote(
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

    fun deleteLocal(path: String, base: MutableMap<String, String>) {
        if (engine.vault.exists(path)) {
            metaStore.tombstone(path, metaStore.nextClock(settings.lanClientId), settings.lanClientId, System.currentTimeMillis())
            files.trash(path)
            if (VaultPathPolicy.isMarkdown(path)) {
                engine.purgeNote(path)
            } else {
                engine.vault.remove(path)
            }
            if (engine.vault.exists(path)) throw IllegalStateException("local delete failed: $path")
        }
        base.remove(path)
    }

    fun preserveLocalConflict(entry: LanFileOps.Entry, conflictPath: String) {
        com.flareins.app.data.ConflictCopyStore.write(
            engine = engine,
            sourcePath = entry.path,
            targetPath = conflictPath,
            content = engine.vault.readBytes(entry.path),
            encoding = if (entry.binary) "base64" else "utf8",
        )
    }

    suspend fun preserveRemoteConflict(conn: LanConnection, remote: FileEntry, now: Long): String? =
        runCatching<String?> {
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

    suspend fun fetchConflictContent(path: String, expectedHash: String?): ByteArray? {
        val conn = connectionProvider() ?: return null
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

    fun preserveCurrentFile(path: String, conflictPath: String) {
        com.flareins.app.data.ConflictCopyStore.write(
            engine = engine,
            sourcePath = path,
            targetPath = conflictPath,
            content = engine.vault.readBytes(path),
            encoding = if (VaultPathPolicy.isText(path)) "utf8" else "base64",
        )
    }

    fun recordConflict(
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
        onConflictsChanged()
    }

    fun preserveDeleteConflict(path: String, entry: LanFileOps.Entry?, now: Long): String? {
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

    private companion object {
        const val CHUNK_THRESHOLD = 1024 * 1024
        const val CHUNK_SIZE = 256 * 1024
    }
}
