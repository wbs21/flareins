package com.flareins.app.lan

import com.flareins.app.data.NotesSyncSettings
import com.flareins.app.data.RecoveryManager
import com.flareins.engine.Engine
import kotlinx.coroutines.runBlocking
import com.flareins.engine.VaultWriteLock
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeNoException
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.io.ByteArrayOutputStream
import java.io.ByteArrayInputStream
import java.io.DataInputStream
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.file.Files
import java.security.MessageDigest
import kotlin.concurrent.thread

@RunWith(RobolectricTestRunner::class)
class LanBidirectionalSyncTest {
    @Test
    fun missingRemoteFileAfterBaselineDeletesLocalFile() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val root = File(context.cacheDir, "remote-missing-${System.nanoTime()}").apply { mkdirs() }
        val engine = Engine(
            vaultRoot = File(root, "vault"),
            indexFile = File(root, "index/index.sqlite"),
        )
        val code = "remote-missing-test"
        val path = "pages/keep.md"
        val content = "---\ntags: []\n---\nkeep me"
        engine.createNote(path, content)
        val remote = mutableMapOf(path to content)
        val server = TestSyncServer(code, remote)
        server.start()

        val settings = NotesSyncSettings(context)
        settings.syncCode = code
        settings.lanFirstConnectStartedAt = 0
        settings.lanFirstConnectDurationMs = 0
        val state = LanSyncState(context)
        state.saveBase(emptyMap())
        state.clearConflicts()
        val service = LanService(
            context = context,
            engineProvider = { engine },
            settings = settings,
        )

        try {
            val peer = LanDiscovery.Peer("Test Desktop", "127.0.0.1", server.port)
            settings.confirmInitialSync(peer.name)
            val first = service.connectAndSync(peer)
            assertEquals(0, first.deleted)
            assertTrue(engine.vault.exists(path))
            assertEquals(sha256(content.toByteArray()), state.loadBase()[path])

            server.disconnectClient()
            Thread.sleep(100)
            remote.remove(path)
            settings.confirmInitialSync(peer.name)
            val second = service.connectAndSync(peer)

            assertEquals(1, second.deleted)
            assertFalse(engine.vault.exists(path))
            assertNull(state.loadBase()[path])
            val trashCopy = File(engine.vault.root, ".flareins/sync-trash")
                .walkTopDown()
                .filter { it.isFile && it.name == "keep.md" }
                .single()
            assertEquals(content, trashCopy.readText())
            val snapshotCopy = File(engine.vault.root, ".flareins/sync-snapshots")
                .walkTopDown()
                .filter { it.isFile && it.name == "keep.md" }
                .last()
            assertEquals(content, snapshotCopy.readText())
        } finally {
            service.disconnect()
            service.stopDiscovery()
            server.close()
            state.clearConflicts()
            state.saveBase(emptyMap())
            engine.close()
            root.deleteRecursively()
        }
    }

    @Test
    fun remoteDeleteWithLocalEditOpensConflictInsteadOfUploading() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val root = File(context.cacheDir, "delete-conflict-${System.nanoTime()}").apply { mkdirs() }
        val engine = Engine(
            vaultRoot = File(root, "vault"),
            indexFile = File(root, "index/index.sqlite"),
        )
        val code = "delete-conflict-test"
        val path = "pages/edited.md"
        val original = "---\ntags: []\n---\noriginal"
        engine.createNote(path, original)
        val remote = mutableMapOf(path to original)
        val server = TestSyncServer(code, remote)
        server.start()

        val settings = NotesSyncSettings(context)
        settings.syncCode = code
        settings.lanFirstConnectStartedAt = 0
        settings.lanFirstConnectDurationMs = 0
        val state = LanSyncState(context)
        state.saveBase(emptyMap())
        state.clearConflicts()
        val service = LanService(context, { engine }, settings)

        try {
            val peer = LanDiscovery.Peer("Test Desktop", "127.0.0.1", server.port)
            settings.confirmInitialSync(peer.name)
            service.connectAndSync(peer)
            server.disconnectClient()
            Thread.sleep(100)

            // Desktop deletes while the phone edits the same file.
            remote.remove(path)
            engine.updateNote(path, "---\ntags: []\n---\nphone edit")
            settings.confirmInitialSync(peer.name)
            val result = service.connectAndSync(peer)

            assertEquals(0, result.uploaded)
            assertEquals(0, result.deleted)
            assertEquals(1, result.conflicts)
            assertTrue(engine.vault.exists(path))
            assertFalse(remote.containsKey(path))
            val conflict = state.loadConflicts().single()
            assertEquals(ConflictType.DELETE_MODIFY, conflict.conflictType)
            assertTrue(conflict.conflictPath != null)
        } finally {
            service.disconnect()
            service.stopDiscovery()
            server.close()
            state.clearConflicts()
            state.saveBase(emptyMap())
            engine.close()
            root.deleteRecursively()
        }
    }

    @Test
    fun bulkRemoteDeletionIsBlockedAndSnapshotted() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val root = File(context.cacheDir, "remote-bulk-${System.nanoTime()}").apply { mkdirs() }
        val engine = Engine(
            vaultRoot = File(root, "vault"),
            indexFile = File(root, "index/index.sqlite"),
        )
        val code = "remote-bulk-test"
        val files = (1..4).associate { index ->
            val path = "pages/keep-$index.md"
            val content = "---\ntags: []\n---\nkeep $index"
            engine.createNote(path, content)
            path to content
        }
        val remote = files.toMutableMap()
        val server = TestSyncServer(code, remote)
        server.start()

        val settings = NotesSyncSettings(context)
        settings.syncCode = code
        settings.lanFirstConnectStartedAt = 0
        settings.lanFirstConnectDurationMs = 0
        val state = LanSyncState(context)
        state.saveBase(emptyMap())
        state.clearConflicts()
        val service = LanService(context, { engine }, settings)

        try {
            val peer = LanDiscovery.Peer("Test Desktop", "127.0.0.1", server.port)
            settings.confirmInitialSync(peer.name)
            service.connectAndSync(peer)
            server.disconnectClient()
            Thread.sleep(100)
            remote.clear()

            settings.confirmInitialSync(peer.name)

            val result = service.connectAndSync(peer)

            assertEquals(0, result.deleted)
            assertEquals(4, result.conflicts)
            assertTrue(files.keys.all(engine.vault::exists))
            assertTrue(File(engine.vault.root, ".flareins/sync-snapshots").walkTopDown().any { it.isFile })
            assertTrue(state.loadConflicts().all { it.kind == "bulk-delete-guard" })
        } finally {
            service.disconnect()
            service.stopDiscovery()
            server.close()
            state.clearConflicts()
            state.saveBase(emptyMap())
            engine.close()
            root.deleteRecursively()
        }
    }

    @Test
    fun localSymlinksAreNeverUploaded() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val root = File(context.cacheDir, "symlink-${System.nanoTime()}").apply { mkdirs() }
        val engine = Engine(
            vaultRoot = File(root, "vault"),
            indexFile = File(root, "index/index.sqlite"),
        )
        val outside = File(root, "outside.bin").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val link = File(engine.vault.root, "attachments/linked.bin")
        link.parentFile?.mkdirs()
        try {
            Files.createSymbolicLink(link.toPath(), outside.toPath())
        } catch (error: Exception) {
            assumeNoException(error)
        }

        val code = "symlink-test"
        val remote = mutableMapOf<String, String>()
        val server = TestSyncServer(code, remote)
        server.start()
        val settings = NotesSyncSettings(context)
        settings.syncCode = code
        settings.lanFirstConnectStartedAt = 0
        settings.lanFirstConnectDurationMs = 0
        val state = LanSyncState(context)
        state.saveBase(emptyMap())
        state.clearConflicts()
        val service = LanService(context, { engine }, settings)

        try {
            val peer = LanDiscovery.Peer("Test Desktop", "127.0.0.1", server.port)
            settings.confirmInitialSync(peer.name)
            val result = service.connectAndSync(peer)
            assertEquals(0, result.uploaded)
            assertTrue(remote.isEmpty())
        } finally {
            service.disconnect()
            service.stopDiscovery()
            server.close()
            state.clearConflicts()
            state.saveBase(emptyMap())
            engine.close()
            root.deleteRecursively()
        }
    }

    @Test
    fun attachmentSyncCanBeDisabledWithoutDeletingLocalFiles() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val root = File(context.cacheDir, "markdown-only-${System.nanoTime()}").apply { mkdirs() }
        val engine = Engine(
            vaultRoot = File(root, "vault"),
            indexFile = File(root, "index/index.sqlite"),
        )
        engine.createNote("pages/note.md", "---\ntags: []\n---\nnote")
        engine.vault.writeBytes(
            ByteArrayInputStream(byteArrayOf(1, 2, 3)),
            "attachments/local.bin",
        )
        val code = "markdown-only-test"
        val remote = mutableMapOf<String, String>()
        val server = TestSyncServer(code, remote)
        server.start()
        val settings = NotesSyncSettings(context)
        settings.syncCode = code
        settings.syncAttachmentsEnabled = false
        settings.lanFirstConnectStartedAt = 0
        settings.lanFirstConnectDurationMs = 0
        val state = LanSyncState(context)
        state.saveBase(emptyMap())
        state.clearConflicts()
        val service = LanService(context, { engine }, settings)

        try {
            settings.confirmInitialSync("Test Desktop")
            service.connectAndSync(LanDiscovery.Peer("Test Desktop", "127.0.0.1", server.port))
            assertTrue(remote.containsKey("pages/note.md"))
            assertFalse(remote.containsKey("attachments/local.bin"))
            assertTrue(engine.vault.exists("attachments/local.bin"))
        } finally {
            service.disconnect()
            service.stopDiscovery()
            server.close()
            state.clearConflicts()
            state.saveBase(emptyMap())
            settings.syncAttachmentsEnabled = true
            engine.close()
            root.deleteRecursively()
        }
    }

    @Test
    fun syncsBothDirectionsAndPreservesConflictCopies() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val root = File(context.cacheDir, "bidirectional-${System.nanoTime()}").apply { mkdirs() }
        val engine = Engine(
            vaultRoot = File(root, "vault"),
            indexFile = File(root, "index/index.sqlite"),
        )
        val code = "bidirectional-test"
        val base = "---\ntags: []\n---\nshared base"
        engine.createNote("pages/local.md", "---\ntags: []\n---\nlocal only")
        engine.createNote("pages/shared.md", base)

        val remote = mutableMapOf(
            "pages/remote.md" to "---\ntags: []\n---\nremote only",
            "pages/shared.md" to base,
        )
        val server = TestSyncServer(code, remote)
        server.start()

        val settings = NotesSyncSettings(context)
        settings.syncCode = code
        settings.lanFirstConnectStartedAt = 0
        settings.lanFirstConnectDurationMs = 0
        val state = LanSyncState(context)
        state.saveBase(emptyMap())
        state.clearConflicts()
        val service = LanService(
            context = context,
            engineProvider = { engine },
            settings = settings,
        )

        try {
            val peer = LanDiscovery.Peer("Test Desktop", "127.0.0.1", server.port)
            service.beginFirstConnectAttempt()
            settings.confirmInitialSync(peer.name)
            val first = service.connectAndSync(peer)
            assertTrue(service.firstConnectDurationMs() in 1..60_000)
            assertEquals(1, first.uploaded)
            assertEquals(1, first.downloaded)
            assertEquals("---\ntags: []\n---\nremote only", engine.vault.read("pages/remote.md"))
            assertEquals("---\ntags: []\n---\nlocal only", remote.getValue("pages/local.md"))

            server.disconnectClient()
            Thread.sleep(100)
            engine.createNote("pages/resume-local.md", "---\ntags: []\n---\nresume local")
            remote["pages/resume-remote.md"] = "---\ntags: []\n---\nresume remote"
            val resumed = service.resumeLastSession()
            assertTrue(resumed != null)
            assertTrue((resumed?.uploaded ?: 0) >= 1)
            assertTrue((resumed?.downloaded ?: 0) >= 1)
            assertEquals("---\ntags: []\n---\nresume remote", engine.vault.read("pages/resume-remote.md"))
            assertEquals("---\ntags: []\n---\nresume local", remote.getValue("pages/resume-local.md"))

            engine.updateNote("pages/shared.md", "---\ntags: []\n---\nlocal edit")
            remote["pages/shared.md"] = "---\ntags: []\n---\nremote edit"
            settings.confirmInitialSync(peer.name)
            val second = service.connectAndSync(peer)
            assertEquals(1, second.conflicts)
            assertEquals("---\ntags: []\n---\nremote edit", engine.vault.read("pages/shared.md"))
            assertEquals("---\ntags: []\n---\nremote edit", remote.getValue("pages/shared.md"))

            val conflict = LanSyncState(context).loadConflicts().single()
            assertTrue(conflict.conflictPath != null)
            val copy = com.flareins.app.data.ConflictCopyStore.read(engine, conflict.conflictPath!!)
            assertEquals("---\ntags: []\n---\nlocal edit", copy?.text)
            assertFalse(remote.containsKey(conflict.conflictPath!!))

            service.repairPairing()
            assertFalse(settings.lanAutoSyncEnabled)
            assertEquals("", settings.lastLanPeerHost)
            assertNull(service.resumeLastSession())
        } finally {
            service.disconnect()
            service.stopDiscovery()
            server.close()
            state.clearConflicts()
            state.saveBase(emptyMap())
            engine.close()
            root.deleteRecursively()
        }
    }

    @Test
    fun qrPairingRunsBeforeTheFirstSync() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val root = File(context.cacheDir, "qr-pair-${System.nanoTime()}").apply { mkdirs() }
        val engine = Engine(
            vaultRoot = File(root, "vault"),
            indexFile = File(root, "index/index.sqlite"),
        )
        val path = "pages/qr-pair.md"
        val content = "---\ntags: []\n---\nqr pair"
        engine.createNote(path, content)
        val remote = mutableMapOf<String, String>()
        val server = TestSyncServer("qr-pair-test", remote)
        server.start()

        val settings = NotesSyncSettings(context)
        settings.syncCode = "qr-pair-test"
        settings.lanFirstConnectStartedAt = 0
        settings.lanFirstConnectDurationMs = 0
        val state = LanSyncState(context)
        state.saveBase(emptyMap())
        state.clearConflicts()
        val service = LanService(context, { engine }, settings)

        try {
            val peer = LanDiscovery.Peer("Test Desktop", "127.0.0.1", server.port)
            assertTrue(service.pairWith(peer))

            settings.confirmInitialSync(peer.name)

            val summary = service.connectAndSync(peer)
            assertEquals(1, summary.uploaded)
            assertEquals(content, remote.getValue(path))
        } finally {
            service.disconnect()
            service.stopDiscovery()
            server.close()
            state.clearConflicts()
            state.saveBase(emptyMap())
            engine.close()
            root.deleteRecursively()
        }
    }

    @Test
    fun causalSyncAdvancesClockForLocalEditsAndUpdatesRemote() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val root = File(context.cacheDir, "causal-${System.nanoTime()}").apply { mkdirs() }
        val engine = Engine(
            vaultRoot = File(root, "vault"),
            indexFile = File(root, "index/index.sqlite"),
        )
        val path = "pages/causal-${System.nanoTime()}.md"
        engine.createNote(path, "---\ntags: []\n---\nfirst")
        val remote = mutableMapOf<String, String>()
        val server = TestSyncServer("causal-test-code", remote, clockAware = true)
        server.start()

        val settings = NotesSyncSettings(context)
        settings.syncCode = "causal-test-code"
        settings.lanFirstConnectStartedAt = 0
        settings.lanFirstConnectDurationMs = 0
        LanSyncState(context).clearConflicts()
        val service = LanService(context, { engine }, settings)

        try {
            val peer = LanDiscovery.Peer("Causal Desktop", "127.0.0.1", server.port)
            settings.confirmInitialSync(peer.name)
            val initial = service.connectAndSync(peer)
            assertEquals(1, initial.uploaded)
            assertEquals("---\ntags: []\n---\nfirst", remote[path])

            server.disconnectClient()
            Thread.sleep(100)
            engine.updateNote(path, "---\ntags: []\n---\nsecond")
            settings.confirmInitialSync(peer.name)
            val updated = service.connectAndSync(peer)

            assertEquals(1, updated.uploaded)
            assertEquals(0, updated.conflicts)
            assertEquals("---\ntags: []\n---\nsecond", remote[path])
            assertTrue(LanSyncState(context).loadConflicts().isEmpty())

            val remoteOnlyPath = "pages/remote-size-${System.nanoTime()}.md"
            val remoteOnly = "---\ntags: []\n---\nremote-size-check"
            server.putAsCausal(
                remoteOnlyPath,
                remoteOnly,
                VectorClock(mapOf("desktop" to 1L)),
            )
            val pulled = service.syncNow()
            assertEquals(1, pulled.downloaded)
            assertEquals(remoteOnly, engine.vault.read(remoteOnlyPath))
            assertEquals(
                remoteOnly.toByteArray().size.toLong(),
                com.flareins.app.data.SyncMetaStore(context).meta(remoteOnlyPath)?.size,
            )

            server.disconnectClient()
            Thread.sleep(100)
            server.deleteAsCausal(path, server.nextClock(path, settings.lanClientId))
            settings.confirmInitialSync(peer.name)
            val deleted = service.connectAndSync(peer)

            assertEquals(1, deleted.deleted)
            assertFalse(engine.vault.exists(path))
            assertTrue(
                File(engine.vault.root, ".flareins/sync-trash").walkTopDown()
                    .any { it.isFile && it.name == path.substringAfterLast('/') },
            )
        } finally {
            service.disconnect()
            service.stopDiscovery()
            server.close()
            LanSyncState(context).clearConflicts()
            engine.close()
            root.deleteRecursively()
        }
    }

    @Test
    fun clockAwareConflictCapturesTheRemoteVersionForResolution() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val root = File(context.cacheDir, "conflict-capture-${System.nanoTime()}").apply { mkdirs() }
        val engine = Engine(
            vaultRoot = File(root, "vault"),
            indexFile = File(root, "index/index.sqlite"),
        )
        val path = "pages/capture-${System.nanoTime()}.md"
        val base = "---\ntags: []\n---\nbase"
        engine.createNote(path, base)
        val remote = mutableMapOf(path to base)
        val server = TestSyncServer("capture-test-code", remote, clockAware = true)
        server.start()

        val settings = NotesSyncSettings(context)
        settings.syncCode = "capture-test-code"
        settings.lanFirstConnectStartedAt = 0
        settings.lanFirstConnectDurationMs = 0
        LanSyncState(context).clearConflicts()
        val service = LanService(context, { engine }, settings)
        val peer = LanDiscovery.Peer("Capture Desktop", "127.0.0.1", server.port)

        try {
            settings.confirmInitialSync(peer.name)
            service.connectAndSync(peer)
            server.disconnectClient()
            Thread.sleep(100)

            val localEdit = "---\ntags: []\n---\nlocal edit"
            val remoteEdit = "---\ntags: []\n---\nremote edit"
            engine.updateNote(path, localEdit)
            server.putAsCausal(path, remoteEdit, server.nextClock(path, "desktop"))

            settings.confirmInitialSync(peer.name)

            val summary = service.connectAndSync(peer)
            assertEquals(1, summary.conflicts)
            assertEquals(localEdit, engine.vault.read(path))

            val conflict = LanSyncState(context).loadConflicts().single()
            val remoteCopy = conflict.remoteConflictPath
            assertTrue(remoteCopy != null)
            assertEquals(
                remoteEdit,
                com.flareins.app.data.ConflictCopyStore.read(engine, remoteCopy!!)?.text,
            )
            assertFalse(remote.containsKey(remoteCopy))
        } finally {
            service.disconnect()
            service.stopDiscovery()
            server.close()
            LanSyncState(context).clearConflicts()
            engine.close()
            root.deleteRecursively()
        }
    }

    @Test
    fun repeatedCausalEditsConvergeWithoutConflicts() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val root = File(context.cacheDir, "causal-repeat-${System.nanoTime()}").apply { mkdirs() }
        val engine = Engine(
            vaultRoot = File(root, "vault"),
            indexFile = File(root, "index/index.sqlite"),
        )
        val path = "pages/causal-repeat-${System.nanoTime()}.md"
        engine.createNote(path, "---\ntags: []\n---\nversion 0")
        val remote = mutableMapOf<String, String>()
        val server = TestSyncServer("causal-repeat-code", remote, clockAware = true)
        server.start()

        val settings = NotesSyncSettings(context)
        settings.syncCode = "causal-repeat-code"
        settings.lanFirstConnectStartedAt = 0
        settings.lanFirstConnectDurationMs = 0
        LanSyncState(context).clearConflicts()
        val service = LanService(context, { engine }, settings)
        val peer = LanDiscovery.Peer("Repeat Desktop", "127.0.0.1", server.port)

        try {
            repeat(8) { index ->
                engine.updateNote(path, "---\ntags: []\n---\nversion ${index + 1}")
                settings.confirmInitialSync(peer.name)
                val summary = service.connectAndSync(peer)
                assertEquals(0, summary.conflicts)
                assertEquals(
                    "---\ntags: []\n---\nversion ${index + 1}",
                    remote[path],
                )
                server.disconnectClient()
                Thread.sleep(30)
            }
            assertTrue(LanSyncState(context).loadConflicts().isEmpty())
        } finally {
            service.disconnect()
            service.stopDiscovery()
            server.close()
            LanSyncState(context).clearConflicts()
            engine.close()
            root.deleteRecursively()
        }
    }

    private class TestSyncServer(
        private val code: String,
        private val remote: MutableMap<String, String>,
        private val clockAware: Boolean = false,
    ) {
        private val server = ServerSocket(0, 1, InetAddress.getLoopbackAddress())
        val port: Int get() = server.localPort
        private val key = LanProtocol.sessionKey(code)
        private var client: Socket? = null
        private val remoteVcs = mutableMapOf<String, VectorClock>()
        private val remoteTombstones = mutableMapOf<String, VectorClock>()

        fun start() {
            thread(isDaemon = true, name = "bidirectional-test-server") {
                while (!server.isClosed) {
                    runCatching {
                        val socket = server.accept()
                        client = socket
                        serve(socket)
                    }
                }
            }
        }

        fun disconnectClient() {
            runCatching { client?.close() }
            client = null
        }

        fun close() {
            disconnectClient()
            runCatching { server.close() }
        }

        fun deleteAsCausal(path: String, vc: VectorClock) {
            remote.remove(path)
            remoteVcs.remove(path)
            remoteTombstones[path] = vc
        }

        fun putAsCausal(path: String, content: String, vc: VectorClock) {
            remote[path] = content
            remoteVcs[path] = vc
            remoteTombstones.remove(path)
        }

        fun nextClock(path: String, node: String): VectorClock =
            (remoteVcs[path] ?: VectorClock()).increment(node)

        private fun serve(socket: Socket) {
            val hello = read(socket) as Message.Hello
            write(
                socket,
                Message.HelloResponse(
                    LanProtocol.VERSION,
                    LanProtocol.challengeResponse(hello.challenge, code),
                    listOf(
                        LanProtocol.CAPABILITY_ATTACHMENTS,
                        LanProtocol.CAPABILITY_BIDIRECTIONAL,
                        LanProtocol.CAPABILITY_DEVICE_CONFIRMATION,
                        *if (clockAware) arrayOf(LanProtocol.CAPABILITY_CLOCKS) else emptyArray(),
                    ),
                ),
            )
            runCatching {
                while (!socket.isClosed) {
                    when (val message = read(socket)) {
                        Message.Ping -> write(socket, Message.Pong)
                        is Message.PairRequest -> write(
                            socket,
                            Message.PairResult(approved = true),
                        )
                        Message.RequestFileList -> write(
                            socket,
                            Message.FileList(remote.map { (path, content) ->
                                FileEntry(
                                    path,
                                    sha256(content.toByteArray()),
                                    0,
                                    vc = remoteVcs[path],
                                )
                            }, tombstones = remoteTombstones.map { (path, vc) ->
                                FileEntry(
                                    path = path,
                                    hash = "",
                                    mtime = 0,
                                    vc = vc,
                                    state = FileState.DELETED,
                                )
                            }),
                        )
                        is Message.FileRequest -> {
                            val content = remote[message.path] ?: continue
                            write(
                                socket,
                                Message.FileContent(
                                    message.path,
                                    content,
                                    sha256(content.toByteArray()),
                                    0,
                                ),
                            )
                        }
                        is Message.FileUpload -> {
                            val current = remote[message.path]
                            val currentHash = current?.let { sha256(it.toByteArray()) }
                            val causalAccepted = message.vc != null &&
                                message.hash == currentHash ||
                                message.vc != null &&
                                (
                                    remoteVcs[message.path] == null ||
                                        message.vc.compare(remoteVcs.getValue(message.path)) !=
                                        VectorClockComparison.B_DOMINATES
                                    )
                            if (clockAware && message.vc != null && !causalAccepted) {
                                write(
                                    socket,
                                    Message.FileUploadResult(
                                        message.path,
                                        accepted = false,
                                        hash = currentHash,
                                        conflictPath = null,
                                    ),
                                )
                            } else if (!clockAware && message.baseHash != currentHash) {
                                val conflictPath = "pages/shared-conflict-mobile-test.md"
                                remote[conflictPath] = message.content
                                write(
                                    socket,
                                    Message.FileUploadResult(
                                        message.path,
                                        accepted = false,
                                        hash = currentHash,
                                        conflictPath = conflictPath,
                                    ),
                                )
                            } else {
                                remote[message.path] = message.content
                                remoteTombstones.remove(message.path)
                                message.vc?.let { remoteVcs[message.path] = it }
                                write(
                                    socket,
                                    Message.FileUploadResult(message.path, true, message.hash, null),
                                )
                            }
                        }
                        else -> write(socket, Message.ErrorMessage("unsupported"))
                    }
                }
            }
            runCatching { socket.close() }
        }

        private fun read(socket: Socket): Message {
            val input = DataInputStream(socket.getInputStream())
            val length = input.readInt()
            val box = ByteArray(length)
            input.readFully(box)
            val framed = ByteArrayOutputStream().apply {
                write(byteArrayOf(
                    (length ushr 24).toByte(),
                    (length ushr 16).toByte(),
                    (length ushr 8).toByte(),
                    length.toByte(),
                ))
                write(box)
            }.toByteArray()
            return LanProtocol.decode(framed, key).first
        }

        private fun write(socket: Socket, message: Message) {
            socket.getOutputStream().write(LanProtocol.frame(message, key))
            socket.getOutputStream().flush()
        }

        private fun sha256(bytes: ByteArray): String =
            MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    @Test
    fun keepBothResolutionConvergesAfterTheNextSync() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val root = File(context.cacheDir, "keep-both-e2e-${System.nanoTime()}").apply { mkdirs() }
        val engine = Engine(
            vaultRoot = File(root, "vault"),
            indexFile = File(root, "index/index.sqlite"),
        )
        val code = "keep-both-e2e"
        val path = "pages/both.md"
        val original = "original"
        val remoteEdit = "remote edit"
        val localEdit = "local edit"
        engine.createNote(path, original)
        val remote = mutableMapOf(path to original)
        val server = TestSyncServer(code, remote)
        server.start()

        val settings = NotesSyncSettings(context)
        settings.syncCode = code
        settings.lanFirstConnectStartedAt = 0
        settings.lanFirstConnectDurationMs = 0
        val state = LanSyncState(context)
        state.saveBase(emptyMap())
        state.clearConflicts()
        val service = LanService(context, { engine }, settings)

        try {
            val peer = LanDiscovery.Peer("Test Desktop", "127.0.0.1", server.port)
            settings.confirmInitialSync(peer.name)
            service.connectAndSync(peer)
            server.disconnectClient()
            Thread.sleep(100)

            remote[path] = remoteEdit
            engine.updateNote(path, localEdit)
            settings.confirmInitialSync(peer.name)
            val conflicted = service.connectAndSync(peer)
            assertEquals(1, conflicted.conflicts)
            val conflict = state.loadConflicts().single()

            val recovery = RecoveryManager(
                context = context,
                engineProvider = { engine },
            )
            val applied = recovery.resolveConflict(conflict, ConflictChoice.KEEP_BOTH)
            assertEquals(emptyList<String>(), applied.failedPaths)
            // The conflict pass leaves the remote version live; keep-both saves
            // the local copy as a visible note beside it.
            assertEquals(remoteEdit, engine.vault.read(path).trim())
            val visible = engine.vault.listMarkdownFiles().single { it.contains("(conflict") }
            assertTrue(engine.vault.read(visible).contains(localEdit))
            assertTrue(state.loadConflicts().isEmpty())

            server.disconnectClient()
            Thread.sleep(100)
            settings.confirmInitialSync(peer.name)
            service.connectAndSync(peer)

            assertEquals(remoteEdit, remote[path])
            assertTrue(remote.getValue(visible).contains(localEdit))
        } finally {
            service.disconnect()
            service.stopDiscovery()
            server.close()
            state.clearConflicts()
            state.saveBase(emptyMap())
            engine.close()
            root.deleteRecursively()
        }
    }

    @Test
    fun recordFilesMergeBeforeUploadAndDoNotCreateAConflictCopy() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val root = File(context.cacheDir, "record-merge-${System.nanoTime()}").apply { mkdirs() }
        val engine = Engine(
            vaultRoot = File(root, "vault"),
            indexFile = File(root, "index/index.sqlite"),
        )
        val code = "record-merge-test"
        val path = "FlareIns/tasks/inbox.org"
        val original = "* TODO original\n"
        engine.createNote(path, original)
        val remote = mutableMapOf(path to original)
        val server = TestSyncServer(code, remote, clockAware = true)
        server.start()

        val settings = NotesSyncSettings(context)
        settings.syncCode = code
        settings.lanFirstConnectStartedAt = 0
        settings.lanFirstConnectDurationMs = 0
        val state = LanSyncState(context)
        state.saveBase(emptyMap())
        state.clearConflicts()
        val merger = object : RecordMerger {
            override fun handles(path: String) = path == "FlareIns/tasks/inbox.org"
            override fun merge(path: String, baseText: String?, aText: String, bText: String) = "merged record\n"
        }
        val service = LanService(
            context = context,
            engineProvider = { engine },
            settings = settings,
            recordMerger = merger,
        )

        try {
            val peer = LanDiscovery.Peer("Test Desktop", "127.0.0.1", server.port)
            settings.confirmInitialSync(peer.name)
            service.connectAndSync(peer)
            server.disconnectClient()
            Thread.sleep(100)

            engine.updateNote(path, "* TODO local edit\n")
            server.putAsCausal(path, "* TODO remote edit\n", server.nextClock(path, "desktop"))
            settings.confirmInitialSync(peer.name)
            val summary = service.connectAndSync(peer)

            assertEquals(0, summary.conflicts)
            assertEquals("merged record\n", remote[path])
            assertEquals("merged record\n", engine.vault.read(path))
            assertTrue(state.loadConflicts().isEmpty())
        } finally {
            service.disconnect()
            service.stopDiscovery()
            server.close()
            state.clearConflicts()
            state.saveBase(emptyMap())
            engine.close()
            root.deleteRecursively()
        }
    }

    @Test
    fun unmodifiedRecordFileFollowsARemoteDelete() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val root = File(context.cacheDir, "record-delete-${System.nanoTime()}").apply { mkdirs() }
        val engine = Engine(
            vaultRoot = File(root, "vault"),
            indexFile = File(root, "index/index.sqlite"),
        )
        val code = "record-delete-test"
        val path = "FlareIns/checkins/reading.org"
        val original = "#+TITLE: Reading\n* 2026-12\n- [2026-12-08]\n"
        engine.createNote(path, original)
        val remote = mutableMapOf(path to original)
        val server = TestSyncServer(code, remote, clockAware = true)
        server.start()

        val settings = NotesSyncSettings(context)
        settings.syncCode = code
        settings.lanFirstConnectStartedAt = 0
        settings.lanFirstConnectDurationMs = 0
        val state = LanSyncState(context)
        state.saveBase(emptyMap())
        state.clearConflicts()
        val merger = object : RecordMerger {
            override fun handles(path: String) = path.startsWith("FlareIns/checkins/")
            override fun merge(path: String, baseText: String?, aText: String, bText: String) = bText
        }
        val service = LanService(
            context = context,
            engineProvider = { engine },
            settings = settings,
            recordMerger = merger,
        )

        try {
            val peer = LanDiscovery.Peer("Test Desktop", "127.0.0.1", server.port)
            settings.confirmInitialSync(peer.name)
            service.connectAndSync(peer)
            server.disconnectClient()
            Thread.sleep(100)

            server.deleteAsCausal(path, server.nextClock(path, "desktop"))
            settings.confirmInitialSync(peer.name)
            val summary = service.connectAndSync(peer)

            assertEquals(1, summary.deleted)
            assertFalse(engine.vault.exists(path))
        } finally {
            service.disconnect()
            service.stopDiscovery()
            server.close()
            state.clearConflicts()
            state.saveBase(emptyMap())
            engine.close()
            root.deleteRecursively()
        }
    }

    @Test
    fun modifiedRecordFileSurvivesARemoteDelete() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val root = File(context.cacheDir, "record-delete-edit-${System.nanoTime()}").apply { mkdirs() }
        val engine = Engine(
            vaultRoot = File(root, "vault"),
            indexFile = File(root, "index/index.sqlite"),
        )
        val code = "record-delete-edit-test"
        val path = "FlareIns/checkins/reading.org"
        val original = "#+TITLE: Reading\n* 2026-12\n- [2026-12-08]\n"
        val edited = "#+TITLE: Reading\n* 2026-12\n- [2026-12-08]\n- [2026-12-07]\n"
        engine.createNote(path, original)
        val remote = mutableMapOf(path to original)
        val server = TestSyncServer(code, remote, clockAware = true)
        server.start()

        val settings = NotesSyncSettings(context)
        settings.syncCode = code
        settings.lanFirstConnectStartedAt = 0
        settings.lanFirstConnectDurationMs = 0
        val state = LanSyncState(context)
        state.saveBase(emptyMap())
        state.clearConflicts()
        val merger = object : RecordMerger {
            override fun handles(path: String) = path.startsWith("FlareIns/checkins/")
            override fun merge(path: String, baseText: String?, aText: String, bText: String) = bText
        }
        val service = LanService(
            context = context,
            engineProvider = { engine },
            settings = settings,
            recordMerger = merger,
        )

        try {
            val peer = LanDiscovery.Peer("Test Desktop", "127.0.0.1", server.port)
            settings.confirmInitialSync(peer.name)
            service.connectAndSync(peer)
            server.disconnectClient()
            Thread.sleep(100)

            server.deleteAsCausal(path, server.nextClock(path, "desktop"))
            engine.updateNote(path, edited)
            settings.confirmInitialSync(peer.name)
            val summary = service.connectAndSync(peer)

            assertEquals(0, summary.deleted)
            assertTrue(engine.vault.exists(path))
            assertEquals(edited, remote[path])
        } finally {
            service.disconnect()
            service.stopDiscovery()
            server.close()
            state.clearConflicts()
            state.saveBase(emptyMap())
            engine.close()
            root.deleteRecursively()
        }
    }

    @Test
    fun firstSyncNeedsConfirmationAndNeverDeletes() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val root = File(context.cacheDir, "first-sync-${System.nanoTime()}").apply { mkdirs() }
        val engine = Engine(
            vaultRoot = File(root, "vault"),
            indexFile = File(root, "index/index.sqlite"),
        )
        val code = "first-sync-test"
        val path = "pages/local.md"
        val content = "# Local\nkeep me\n"
        engine.createNote(path, content)
        val remote = mutableMapOf<String, String>()
        val server = TestSyncServer(code, remote, clockAware = true)
        server.deleteAsCausal(path, VectorClock(mapOf("desktop" to 1L)))
        server.start()

        val settings = NotesSyncSettings(context)
        settings.syncCode = code
        settings.lanFirstConnectStartedAt = 0
        settings.lanFirstConnectDurationMs = 0
        val state = LanSyncState(context)
        state.saveBase(emptyMap())
        state.clearConflicts()
        val service = LanService(context, { engine }, settings)

        try {
            val peer = LanDiscovery.Peer("Test Desktop", "127.0.0.1", server.port)
            val blocked = runCatching { service.connectAndSync(peer) }.exceptionOrNull()
            assertTrue(blocked is LanError.InitialSyncConfirmationRequired)
            val preview = service.firstSyncPreview.value
            assertEquals(1, preview?.localOnly)
            assertEquals(0, preview?.remoteOnly)

            service.confirmInitialSync()
            val summary = service.connectAndSync(peer)

            assertEquals(0, summary.deleted)
            assertTrue(engine.vault.exists(path))
            assertEquals(content, remote[path])
        } finally {
            service.disconnect()
            service.stopDiscovery()
            server.close()
            state.clearConflicts()
            state.saveBase(emptyMap())
            settings.confirmedInitialSyncPeers = emptySet()
            engine.close()
            root.deleteRecursively()
        }
    }
    @Test
    fun syncCallbackRunsAfterTheVaultGateIsReleased() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val root = File(context.cacheDir, "sync-callback-${System.nanoTime()}").apply { mkdirs() }
        val engine = Engine(
            vaultRoot = File(root, "vault"),
            indexFile = File(root, "index/index.sqlite"),
        )
        val code = "sync-callback-test"
        val path = "pages/hello.md"
        val content = "---\ntags: []\n---\nhello"
        val remote = mutableMapOf(path to content)
        val server = TestSyncServer(code, remote, clockAware = true)
        server.start()

        val settings = NotesSyncSettings(context)
        settings.syncCode = code
        settings.lanFirstConnectStartedAt = 0
        settings.lanFirstConnectDurationMs = 0
        val state = LanSyncState(context)
        state.saveBase(emptyMap())
        state.clearConflicts()
        val gateMutex = Mutex()
        val gate = object : VaultWriteLock {
            override suspend fun <T> withLock(block: suspend () -> T): T =
                gateMutex.withLock { block() }

            override fun <T> withLockBlocking(block: () -> T): T =
                runBlocking { gateMutex.withLock { block() } }
        }
        var callbackRan = false
        var gateHeldDuringCallback = true
        val service = LanService(
            context = context,
            engineProvider = { engine },
            settings = settings,
            vaultGate = gate,
            onVaultSynced = {
                callbackRan = true
                gateHeldDuringCallback = gateMutex.isLocked
            },
        )

        try {
            val peer = LanDiscovery.Peer("Test Desktop", "127.0.0.1", server.port)
            settings.confirmInitialSync(peer.name)
            service.connectAndSync(peer)

            assertTrue(callbackRan)
            assertFalse("discarded-state refresh must not re-enter the write lock", gateHeldDuringCallback)
        } finally {
            service.disconnect()
            service.stopDiscovery()
            server.close()
            state.clearConflicts()
            state.saveBase(emptyMap())
            engine.close()
            root.deleteRecursively()
        }
    }

}
