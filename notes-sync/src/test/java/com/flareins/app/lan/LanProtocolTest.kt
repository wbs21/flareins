package com.flareins.app.lan

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.json.JSONObject
import org.robolectric.RobolectricTestRunner
import java.util.Base64

@RunWith(RobolectricTestRunner::class)
class LanProtocolTest {
    @Test
    fun sharedContractVectorsMatchDesktopImplementation() {
        val fixture = javaClass.classLoader!!.getResourceAsStream("lan-protocol-vectors.json")
            ?.bufferedReader()
            ?.use { JSONObject(it.readText()) }
            ?: error("missing lan-protocol-vectors.json")
        val code = fixture.getString("code")
        val permanentKey = fixture.getString("permanentKey")

        assertEquals(LanProtocol.VERSION, fixture.getInt("protocolVersion"))
        assertEquals(
            fixture.getString("sessionKeyBase64"),
            Base64.getEncoder().encodeToString(LanProtocol.sessionKey(code)),
        )
        assertEquals(fixture.getString("codeTag"), LanProtocol.codeTag(code))
        assertEquals(
            fixture.getString("challengeResponse"),
            LanProtocol.challengeResponse(fixture.getString("challenge"), code),
        )
        assertEquals(fixture.getString("keyId"), LanProtocol.keyId(permanentKey))
        assertEquals(fixture.getString("frameContext"), LanProtocol.frameContext())
        assertEquals(
            listOf(
                LanProtocol.CAPABILITY_ATTACHMENTS,
                LanProtocol.CAPABILITY_BIDIRECTIONAL,
                LanProtocol.CAPABILITY_DEVICE_CONFIRMATION,
                LanProtocol.CAPABILITY_HISTORY,
                LanProtocol.CAPABILITY_CLOCKS,
                LanProtocol.CAPABILITY_AAD,
                LanProtocol.CAPABILITY_RENAME,
                LanProtocol.CAPABILITY_CHUNKS,
                LanProtocol.CAPABILITY_PAIR_KEY,
                LanProtocol.CAPABILITY_KEY_ID,
                LanProtocol.CAPABILITY_REPLAY,
                LanProtocol.CAPABILITY_PAGED_LIST,
            ),
            fixture.getJSONArray("capabilities").let { array ->
                (0 until array.length()).map(array::getString)
            },
        )
    }

    @Test
    fun vectorClockMetadataSurvivesFraming() {
        val key = LanProtocol.sessionKey("test-sync-code")
        val vc = VectorClock(mapOf("phone" to 3L, "desktop" to 2L))
        val list = Message.FileList(
            entries = listOf(
                FileEntry("pages/a.md", "hash-a", 1L, vc = vc, state = FileState.LIVE, updatedBy = "phone"),
            ),
            knowledge = vc,
            tombstones = listOf(
                FileEntry("pages/gone.md", "", 2L, vc = vc, state = FileState.DELETED),
            ),
        )
        val decoded = LanProtocol.decode(LanProtocol.frame(list, key), key).first as Message.FileList
        assertEquals(vc, decoded.entries.first().vc)
        assertEquals(FileState.LIVE, decoded.entries.first().state)
        assertEquals(vc, decoded.knowledge)
        assertEquals(FileState.DELETED, decoded.tombstones.first().state)

        val upload = Message.FileUpload(
            path = "pages/a.md", content = "x", hash = "h", mtime = 1L, vc = vc, author = "phone",
        )
        val decodedUpload = LanProtocol.decode(LanProtocol.frame(upload, key), key).first
        assertEquals(upload, decodedUpload)
    }

    @Test
    fun aadBindsCiphertextToContext() {
        val key = LanProtocol.sessionKey("test-sync-code")
        val frame = LanProtocol.frame(Message.Ping, key, LanProtocol.frameContext())
        val decoded = LanProtocol.decode(frame, key, LanProtocol.frameContext()).first
        assertEquals(Message.Ping, decoded)
        assertThrows(Exception::class.java) {
            LanProtocol.decode(frame, key, "wrong-context")
        }
    }

    @Test
    fun renameAndChunkMessagesRoundTrip() {
        val key = LanProtocol.sessionKey("test-sync-code")
        val vc = VectorClock(mapOf("phone" to 1L))
        val rename = Message.FileRename("pages/a.md", "pages/b.md", "h1", 10L, vc)
        val chunkStart = Message.FileChunkStart("pages/b.md", "t1", 100L, 2, "hash", null, 10L, "utf8", vc)
        val chunk = Message.FileChunk("t1", 0, "YWJj")
        val end = Message.FileChunkEnd("t1")
        assertEquals(rename, LanProtocol.decode(LanProtocol.frame(rename, key), key).first)
        assertEquals(chunkStart, LanProtocol.decode(LanProtocol.frame(chunkStart, key), key).first)
        assertEquals(chunk, LanProtocol.decode(LanProtocol.frame(chunk, key), key).first)
        assertEquals(end, LanProtocol.decode(LanProtocol.frame(end, key), key).first)
    }

    @Test
    fun capabilitiesAndBase64ContentRoundTrip() {
        val key = LanProtocol.sessionKey("test-sync-code")
        val hello = Message.Hello(
            LanProtocol.VERSION,
            "challenge",
            listOf(LanProtocol.CAPABILITY_ATTACHMENTS),
        )
        val decodedHello = LanProtocol.decode(LanProtocol.frame(hello, key), key)
        assertEquals(hello, decodedHello.first)
        assertArrayEquals(ByteArray(0), decodedHello.second)

        val bytes = byteArrayOf(0, 1, 2, 127, -1)
        val attachment = Message.FileContent(
            path = "attachments/sample.bin",
            content = Base64.getEncoder().encodeToString(bytes),
            hash = "hash",
            mtime = 123,
            encoding = "base64",
        )
        val decodedAttachment = LanProtocol.decode(LanProtocol.frame(attachment, key), key).first
        assertEquals(attachment, decodedAttachment)
        assertTrue((decodedAttachment as Message.FileContent).content.isNotBlank())

        val upload = Message.FileUpload(
            path = "journals/from-mobile.md",
            content = "- uploaded from mobile",
            hash = "upload-hash",
            mtime = 456,
            baseHash = "base-hash",
        )
        assertEquals(upload, LanProtocol.decode(LanProtocol.frame(upload, key), key).first)

        val conflict = Message.FileUploadResult(
            path = upload.path,
            accepted = false,
            hash = "remote-hash",
            conflictPath = "journals/from-mobile-conflict-mobile.md",
        )
        assertEquals(conflict, LanProtocol.decode(LanProtocol.frame(conflict, key), key).first)
    }

    @Test
    fun keyIdFramesSelectThePermanentKeyAndLegacyFramesStillWork() {
        val permanent = "0123456789abcdef0123456789abcdef"
        val kid = LanProtocol.keyId(permanent)
        // Shared vector with plugin/e2e/key-id.ts.
        assertEquals("p:d0890064", kid)
        val codeKey = LanProtocol.sessionKey("code")
        val permanentKey = LanProtocol.sessionKey(permanent)

        val framed = LanProtocol.frame(Message.Ping, permanentKey, kid = kid)
        assertEquals(
            Message.Ping,
            LanProtocol.decode(framed, codeKey) { id -> if (id == kid) permanentKey else null }.first,
        )
        assertThrows(LanError.SyncFailed::class.java) {
            LanProtocol.decode(framed, codeKey) { null }
        }
        assertEquals(Message.Ping, LanProtocol.decode(LanProtocol.frame(Message.Ping, codeKey), codeKey).first)
    }

    @Test
    fun permanentPairingMessagesSurviveFraming() {
        val key = LanProtocol.sessionKey("code")
        val offer = Message.PairKeyOffer("0123456789abcdef0123456789abcdef")
        assertEquals(offer, LanProtocol.decode(LanProtocol.frame(offer, key), key).first)
        val ack = Message.PairKeyAck(true)
        assertEquals(ack, LanProtocol.decode(LanProtocol.frame(ack, key), key).first)
        assertTrue(LanProtocol.isPermanentKeyValid(offer.secret))
        assertTrue(!LanProtocol.isPermanentKeyValid("short"))
    }

    @Test
    fun discoveryCodeTagMatchesDesktopDerivation() {
        // Known-answer vector shared with plugin/e2e/discovery-tag.ts.
        assertEquals(
            "aMvWSy559GHP6zV4QqqdQHd8ShLT3DTMLeoANstax6s=",
            LanProtocol.codeTag("integration-test-code"),
        )
    }

    @Test
    fun discoveryResponseParsesIntoNamedPeer() {
        val peer = LanDiscovery.parsePeer(
            """{"app":"flareins","type":"device","version":1,"name":"FlareIns on Studio","port":8181}""",
            "192.168.1.20",
        )
        assertEquals("FlareIns on Studio", peer?.name)
        assertEquals("192.168.1.20", peer?.host)
        assertEquals(8181, peer?.port)

        assertNull(
            LanDiscovery.parsePeer(
                """{"app":"localsend","type":"device","version":1,"name":"Other","port":53317}""",
                "192.168.1.21",
            )
        )
    }

    @Test
    fun discoveryCodeTagFiltersOtherSyncCodesButAllowsLegacyPeers() {
        val local = LanProtocol.codeTag("integration-test-code")
        val response = { tag: String ->
            """{"app":"flareins","type":"device","version":1,"name":"Desktop","port":8181,"codeTag":"$tag"}"""
        }
        assertEquals(
            "Desktop",
            LanDiscovery.parsePeer(response(local), "192.168.1.20", setOf(local))?.name,
        )
        assertNull(
            LanDiscovery.parsePeer(response(LanProtocol.codeTag("another-code")), "192.168.1.20", setOf(local)),
        )
        // A paired desktop may advertise several tags; one match is enough.
        val other = LanProtocol.codeTag("a-permanent-pairing-key")
        assertEquals(
            "Desktop",
            LanDiscovery.parsePeer(
                """{"app":"flareins","type":"device","version":1,"name":"Desktop","port":8181,"codeTags":["$other","$local"]}""",
                "192.168.1.20",
                setOf(local),
            )?.name,
        )
        assertNull(
            LanDiscovery.parsePeer(
                """{"app":"flareins","type":"device","version":1,"name":"Desktop","port":8181,"codeTags":["$other"]}""",
                "192.168.1.20",
                setOf(local),
            ),
        )
        // Old peers do not advertise a tag; keep the legacy fallback.
        assertEquals(
            "Desktop",
            LanDiscovery.parsePeer(
                """{"app":"flareins","type":"device","version":1,"name":"Desktop","port":8181}""",
                "192.168.1.20",
                setOf(local),
            )?.name,
        )
    }

    @Test
    fun optionalHistoryMessagesRoundTrip() {
        val key = LanProtocol.sessionKey("test-sync-code")
        val entry = HistoryEntry(
            path = "pages/history.md",
            id = "123_abcdef01",
            createdAt = 1_700_000_000L,
            size = 12,
            hash = "hash",
            device = "Studio",
        )
        val list = Message.HistoryList(entry.path, listOf(entry))
        assertEquals(list, LanProtocol.decode(LanProtocol.frame(list, key), key).first)

        val content = Message.HistoryContent(
            path = entry.path,
            id = entry.id,
            createdAt = entry.createdAt,
            content = "旧版本",
            hash = "hash",
            device = "Studio",
            sourceId = "source-id",
        )
        assertEquals(content, LanProtocol.decode(LanProtocol.frame(content, key), key).first)

        val push = Message.HistoryPush(
            listOf(HistorySnapshot(entry.path, entry.id, entry.createdAt, "旧版本", "hash", "Studio")),
        )
        assertEquals(push, LanProtocol.decode(LanProtocol.frame(push, key), key).first)

        val paths = Message.HistoryPaths(listOf(entry.path, "journals/2026-11-30.md"))
        assertEquals(paths, LanProtocol.decode(LanProtocol.frame(paths, key), key).first)
        assertEquals(
            Message.RequestHistoryPaths,
            LanProtocol.decode(LanProtocol.frame(Message.RequestHistoryPaths, key), key).first,
        )
    }

    @Test
    fun pagedListAndReplayMessagesRoundTrip() {
        val key = LanProtocol.sessionKey("test-sync-code")
        val hello = Message.Hello(
            version = LanProtocol.VERSION,
            challenge = "challenge",
            capabilities = listOf(LanProtocol.CAPABILITY_REPLAY),
            nonce = "client-nonce-1234",
        )
        assertEquals(hello, LanProtocol.decode(LanProtocol.frame(hello, key), key).first)

        val response = Message.HelloResponse(
            version = LanProtocol.VERSION,
            challengeResponse = "response",
            capabilities = listOf(LanProtocol.CAPABILITY_REPLAY),
            nonce = "server-nonce-1234",
        )
        assertEquals(response, LanProtocol.decode(LanProtocol.frame(response, key), key).first)

        val request = Message.RequestFileListPaged(
            snapshotId = "snapshot",
            cursor = "250",
            limit = 50,
        )
        assertEquals(request, LanProtocol.decode(LanProtocol.frame(request, key), key).first)

        val list = Message.FileList(
            entries = listOf(FileEntry("pages/a.md", "hash", 1L)),
            snapshotId = "snapshot",
            nextCursor = "1",
            done = false,
        )
        assertEquals(list, LanProtocol.decode(LanProtocol.frame(list, key), key).first)
        assertEquals(
            "${LanProtocol.frameContext()}\u001fc2s\u001f7",
            LanProtocol.replayAad(LanProtocol.frameContext(), "c2s", 7),
        )
    }
}
