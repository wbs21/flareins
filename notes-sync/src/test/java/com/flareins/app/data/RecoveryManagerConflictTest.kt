package com.flareins.app.data

import com.flareins.app.lan.ConflictChoice
import com.flareins.app.lan.ConflictType
import com.flareins.app.lan.FileMeta
import com.flareins.app.lan.FileState
import com.flareins.app.lan.LanSyncState
import com.flareins.app.lan.SyncConflictRecord
import com.flareins.engine.Engine
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.io.File
import java.security.MessageDigest

@RunWith(RobolectricTestRunner::class)
class RecoveryManagerConflictTest {

    private fun newEngine(root: File): Engine = Engine(
        vaultRoot = File(root, "vault"),
        indexFile = File(root, "index/index.sqlite"),
    )

    private fun sha256(text: String): String = MessageDigest.getInstance("SHA-256")
        .digest(text.toByteArray())
        .joinToString("") { "%02x".format(it) }

    private fun storeCopy(
        engine: Engine,
        source: String,
        content: String,
        side: String,
    ): String {
        val target = ConflictCopyStore.pathFor(source, engine.vault::exists)
        ConflictCopyStore.write(
            engine = engine,
            sourcePath = source,
            targetPath = target,
            content = content.toByteArray(),
            side = side,
        )
        return target
    }

    private fun record(
        path: String,
        local: String,
        remote: String,
        localCopy: String?,
        remoteCopy: String?,
    ): SyncConflictRecord {
        val conflict = SyncConflictRecord(
            path = path,
            conflictPath = localCopy,
            remoteConflictPath = remoteCopy,
            kind = "modify-modify",
            localHash = sha256(local),
            remoteHash = sha256(remote),
            createdAt = System.currentTimeMillis(),
            localState = FileState.LIVE,
            remoteState = FileState.LIVE,
            conflictType = ConflictType.MODIFY_MODIFY,
        )
        LanSyncState(RuntimeEnvironment.getApplication()).addConflict(conflict)
        return conflict
    }

    private fun manager(
        engine: Engine,
        resolved: MutableList<FileMeta>,
        remoteContent: (SyncConflictRecord) -> ByteArray? = { null },
    ): RecoveryManager {
        val context = RuntimeEnvironment.getApplication()
        LanSyncState(context).clearConflicts()
        return RecoveryManager(
            context = context,
            engineProvider = { engine },
            onConflictResolved = { resolved += it },
            onConflictRemoteContent = { remoteContent(it) },
        )
    }

    @Test
    fun `keep remote writes the captured remote version over the live note`() = runBlocking {
        val root = File(RuntimeEnvironment.getApplication().cacheDir, "keep-remote-${System.nanoTime()}")
            .apply { mkdirs() }
        val engine = newEngine(root)
        engine.createNote("note.md", "local version")
        val localCopy = storeCopy(engine, "note.md", "local version", "local")
        val remoteCopy = storeCopy(engine, "note.md", "remote version", "remote")
        val resolved = mutableListOf<FileMeta>()
        val manager = manager(engine, resolved)

        val result = manager.resolveConflict(
            record("note.md", "local version", "remote version", localCopy, remoteCopy),
            ConflictChoice.KEEP_REMOTE,
        )

        assertEquals(emptyList<String>(), result.failedPaths)
        assertEquals("remote version", engine.vault.read("note.md"))
        assertFalse(engine.vault.exists(localCopy))
        assertFalse(engine.vault.exists(remoteCopy))
        assertTrue(manager.conflicts().isEmpty())
        assertEquals(sha256("remote version"), resolved.single { it.path == "note.md" }.hash)
    }

    @Test
    fun `keep both keeps the local note and materializes the remote version as a visible note`() = runBlocking {
        val root = File(RuntimeEnvironment.getApplication().cacheDir, "keep-both-${System.nanoTime()}")
            .apply { mkdirs() }
        val engine = newEngine(root)
        engine.createNote("note.md", "local version")
        val localCopy = storeCopy(engine, "note.md", "local version", "local")
        val remoteCopy = storeCopy(engine, "note.md", "remote version", "remote")
        val resolved = mutableListOf<FileMeta>()
        val manager = manager(engine, resolved)

        val result = manager.resolveConflict(
            record("note.md", "local version", "remote version", localCopy, remoteCopy),
            ConflictChoice.KEEP_BOTH,
        )

        assertEquals(emptyList<String>(), result.failedPaths)
        assertEquals("local version", engine.vault.read("note.md"))
        val visible = engine.vault.listMarkdownFiles().filter { it != "note.md" }
        assertEquals(1, visible.size)
        assertTrue(visible.single(), visible.single().contains("(conflict"))
        assertEquals("remote version", engine.vault.read(visible.single()))
        assertFalse(engine.vault.exists(localCopy))
        assertFalse(engine.vault.exists(remoteCopy))
        assertTrue(manager.conflicts().isEmpty())
        assertTrue(resolved.any { it.path == visible.single() })
    }

    @Test
    fun `keep remote falls back to the live fetch for legacy conflicts`() = runBlocking {
        val root = File(RuntimeEnvironment.getApplication().cacheDir, "legacy-${System.nanoTime()}")
            .apply { mkdirs() }
        val engine = newEngine(root)
        engine.createNote("note.md", "local version")
        val localCopy = storeCopy(engine, "note.md", "local version", "local")
        val resolved = mutableListOf<FileMeta>()
        val manager = manager(engine, resolved) { "remote version".toByteArray() }

        val result = manager.resolveConflict(
            record("note.md", "local version", "remote version", localCopy, null),
            ConflictChoice.KEEP_REMOTE,
        )

        assertEquals(emptyList<String>(), result.failedPaths)
        assertEquals("remote version", engine.vault.read("note.md"))
        assertFalse(engine.vault.exists(localCopy))
    }

    @Test
    fun `keep remote fails instead of silently keeping the local file`() = runBlocking {
        val root = File(RuntimeEnvironment.getApplication().cacheDir, "missing-${System.nanoTime()}")
            .apply { mkdirs() }
        val engine = newEngine(root)
        engine.createNote("note.md", "local version")
        val localCopy = storeCopy(engine, "note.md", "local version", "local")
        val resolved = mutableListOf<FileMeta>()
        val manager = manager(engine, resolved)

        val result = manager.resolveConflict(
            record("note.md", "local version", "remote version", localCopy, null),
            ConflictChoice.KEEP_REMOTE,
        )

        assertEquals(listOf("note.md"), result.failedPaths)
        assertEquals("local version", engine.vault.read("note.md"))
        assertEquals(1, manager.conflicts().size)
        assertTrue(resolved.isEmpty())
    }

    @Test
    fun `keep local restores the saved local version after a pull overwrite`() = runBlocking {
        val root = File(RuntimeEnvironment.getApplication().cacheDir, "keep-local-${System.nanoTime()}")
            .apply { mkdirs() }
        val engine = newEngine(root)
        // The pull overwrote the live note with the remote bytes.
        engine.createNote("note.md", "remote version")
        val localCopy = storeCopy(engine, "note.md", "local version", "local")
        val resolved = mutableListOf<FileMeta>()
        val manager = manager(engine, resolved)

        val result = manager.resolveConflict(
            record("note.md", "local version", "remote version", localCopy, null),
            ConflictChoice.KEEP_LOCAL,
        )

        assertEquals(emptyList<String>(), result.failedPaths)
        assertEquals("local version", engine.vault.read("note.md"))
        assertTrue(manager.conflicts().isEmpty())
        assertEquals(sha256("local version"), resolved.single { it.path == "note.md" }.hash)
    }
}
