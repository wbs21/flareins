package com.rrajath.grove.settings.backup

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import com.rrajath.grove.testing.TestGroveApplication
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.FileNotFoundException
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(application = TestGroveApplication::class, sdk = [34])
class SafBackupWriterTest {

    private val tree = "content://tree/backup"
    private val docs = FakeDocs()
    private val writer = SafBackupWriter(docs, NAME)

    private fun bytes(text: String) = text.toByteArray(Charsets.UTF_8)

    @Test
    fun `the file is named after the app, lowercased with dashes for spaces`() {
        assertEquals("flareins-backup.zip", SafBackupWriter.fileNameFor("FlareIns"))
        assertEquals("flareins-debug-backup.zip", SafBackupWriter.fileNameFor("FlareIns Debug"))
    }

    @Test
    fun `creates the file when missing and writes with truncate`() = runTest {
        assertTrue(writer.write(tree, bytes("PK{}")).isSuccess)
        assertEquals(listOf(NAME), docs.names.values.toList())
        assertArrayEquals(bytes("PK{}"), docs.content.values.single())
        assertEquals(listOf("wt"), docs.modes)
    }

    @Test
    fun `an existing file is overwritten in place`() = runTest {
        docs.add("doc1", NAME, "old content that is long")
        assertTrue(writer.write(tree, bytes("new")).isSuccess)
        assertEquals(mapOf("doc1" to "new"), docs.texts())
        assertEquals(0, docs.creates)
    }

    @Test
    fun `the resolved document is cached between writes`() = runTest {
        writer.write(tree, bytes("a"))
        writer.write(tree, bytes("b"))
        assertEquals(1, docs.finds)
        assertEquals("b", docs.texts().values.single())
    }

    @Test
    fun `a write to a vanished cached file re-resolves and recreates it`() = runTest {
        writer.write(tree, bytes("a"))
        docs.vanishAll()
        assertTrue(writer.write(tree, bytes("b")).isSuccess)
        assertEquals("b", docs.texts().values.single())
        assertEquals(2, docs.creates)
    }

    @Test
    fun `a renamed document from the provider is used as returned`() = runTest {
        docs.createName = "flareins-debug-backup (1).zip"
        assertTrue(writer.write(tree, bytes("x")).isSuccess)
        assertEquals("flareins-debug-backup (1).zip", docs.names.values.single())
        writer.write(tree, bytes("y"))
        assertEquals("y", docs.texts().values.single())
    }

    @Test
    fun `a provider rejecting truncate falls back to recreate and plain write`() = runTest {
        docs.add("doc1", NAME, "old content that is long")
        docs.rejectTruncate = true
        assertTrue(writer.write(tree, bytes("new")).isSuccess)
        assertFalse("old doc gone", "doc1" in docs.content)
        assertEquals("new", docs.texts().values.single())
        assertEquals("w", docs.modes.last())
    }

    @Test
    fun `no truncate and no removal fails instead of writing a corrupt tail`() = runTest {
        docs.add("doc1", NAME, "old content that is long")
        docs.rejectTruncate = true
        docs.removeSupported = false
        assertTrue(writer.write(tree, bytes("new")).isFailure)
        assertEquals("old content that is long", docs.texts()["doc1"])
        assertFalse("never a bare w on an existing file", "w" in docs.modes)
    }

    @Test
    fun `an unwritable folder fails`() = runTest {
        docs.createSupported = false
        assertTrue(writer.write(tree, bytes("x")).isFailure)
    }

    @Test
    fun `find returns the backup file or null`() = runTest {
        assertNull(writer.find(tree))
        docs.add("doc1", NAME, "x")
        assertEquals("doc1", writer.find(tree))
    }

    @Test
    fun `versioned writes create timestamped files`() = runTest {
        assertTrue(writer.writeVersioned(tree, bytes("one"), 1_700_000_000_000L).isSuccess)
        assertTrue(docs.names.values.single().matches(Regex("^flareins-debug-full-\\d{8}-\\d{6}\\.zip$")))
        assertEquals("one", docs.texts().values.single())
    }

    @Test
    fun `prune keeps only the newest matching backups`() = runTest {
        docs.add("legacy", "flareins-debug-backup-20250101-000000.zip", "legacy", 50)
        docs.add("old", "flareins-debug-full-20260101-000000.zip", "old", 100)
        docs.add("mid", "flareins-debug-full-20260102-000000.zip", "mid", 200)
        docs.add("new", "flareins-debug-full-20260103-000000.zip", "new", 300)
        docs.add("other", "notes.zip", "other", 400)

        assertEquals(1, writer.pruneFull(tree, keep = 2))
        assertEquals(setOf("legacy", "mid", "new", "other"), docs.names.keys)
        assertEquals(
            setOf(
                "flareins-debug-backup-20250101-000000.zip",
                "flareins-debug-full-20260102-000000.zip",
                "flareins-debug-full-20260103-000000.zip",
                "notes.zip",
            ),
            docs.names.values.toSet(),
        )
    }

    @Test
    fun `incremental writes a manifest and shared objects`() = runTest {
        val zip = zipOf("tasks/inbox.org" to "one", "notes/a.md" to "two")
        val result = writer.writeIncremental(tree, zip, 1_700_000_000_000L)
        assertTrue(result.exceptionOrNull().toString(), result.isSuccess)
        val points = writer.points(tree)
        assertEquals(1, points.size)
        assertEquals(BackupPointKind.INCREMENTAL, points.single().kind)
        val readBack = writer.readPoint(tree, points.single())!!
        val entries = unzip(readBack)
        assertEquals("one", entries["tasks/inbox.org"])
        assertEquals("two", entries["notes/a.md"])
        assertEquals(2, docs.names.keys.count { docs.names[it]!!.startsWith("flareins-obj-") })
    }

    @Test
    fun `incremental reuses unchanged objects and prunes unreferenced ones`() = runTest {
        val first = zipOf("notes/a.md" to "same", "notes/b.md" to "old")
        assertTrue(writer.writeIncremental(tree, first, 1_700_000_000_000L).isSuccess)
        val objectCount = docs.names.values.count { it.startsWith("flareins-obj-") }
        assertEquals(2, objectCount)

        val second = zipOf("notes/a.md" to "same", "notes/b.md" to "new")
        assertTrue(writer.writeIncremental(tree, second, 1_700_000_100_000L).isSuccess)
        assertEquals(3, docs.names.values.count { it.startsWith("flareins-obj-") })

        writer.pruneIncremental(tree, keep = 1)
        val remaining = writer.points(tree)
        assertEquals(1, remaining.size)
        val entries = unzip(writer.readPoint(tree, remaining.single())!!)
        assertEquals("new", entries["notes/b.md"])
        assertEquals(2, docs.names.values.count { it.startsWith("flareins-obj-") })
    }

    @Test
    fun `exists accepts a versioned backup`() = runTest {
        assertFalse(writer.exists(tree))
        docs.add("v", "flareins-debug-backup-20260101-000000.zip", "x", 100)
        assertTrue(writer.exists(tree))
    }



    @Test
    fun `streamed full writes go through the destination stream`() = runTest {
        val zip = zipOf("tasks/inbox.org" to "streamed")
        val result = writer.writeVersionedStreamed(tree, 1_700_000_000_000L) { output ->
            output.write(zip)
            true
        }
        assertTrue(result.isSuccess)
        assertEquals(mapOf("tasks/inbox.org" to "streamed"), unzip(docs.content.values.single()))
    }



    @Test
    fun `a failed manifest removes objects created by that attempt`() = runTest {
        docs.failManifestCreate = true
        val result = writer.writeIncremental(tree, zipOf("notes/a.md" to "one"), 1_700_000_000_000L)
        assertTrue(result.isFailure)
        assertEquals(0, docs.names.values.count { it.startsWith("flareins-obj-") })
        assertEquals(0, docs.names.values.count { it.startsWith("flareins-manifest-") })
    }

    @Test
    fun `streamed incremental writes objects and manifest without a zip`() = runTest {
        val result = writer.writeIncrementalStreamed(tree, 1_700_000_000_000L) { visit ->
            visit("tasks/inbox.org", bytes("one"))
            visit("notes/a.md", bytes("two"))
            true
        }
        assertTrue(result!!.isSuccess)
        val point = writer.points(tree).single()
        val entries = unzip(writer.readPoint(tree, point)!!)
        assertEquals(mapOf("tasks/inbox.org" to "one", "notes/a.md" to "two"), entries)
    }

    @Test
    fun `health reports full and incremental points and missing objects`() = runTest {
        assertTrue(writer.writeVersioned(tree, zipOf("notes/a.md" to "one"), 1_700_000_000_000L).isSuccess)
        assertTrue(writer.writeIncremental(tree, zipOf("notes/a.md" to "two"), 1_700_000_100_000L).isSuccess)
        val points = writer.points(tree)
        assertEquals(
            points.associate { it.id to BackupPointHealth.AVAILABLE },
            writer.health(tree, points),
        )

        val objectId = docs.names.entries.first { it.value.startsWith("flareins-obj-") }.key
        docs.names.remove(objectId)
        docs.content.remove(objectId)
        val incremental = points.first { it.kind == BackupPointKind.INCREMENTAL }
        assertEquals(BackupPointHealth.MISSING, writer.health(tree, listOf(incremental))[incremental.id])
    }

    private fun zipOf(vararg entries: Pair<String, String>): ByteArray {
        val output = ByteArrayOutputStream()
        ZipOutputStream(output).use { zip ->
            entries.forEach { (path, text) ->
                zip.putNextEntry(ZipEntry(path))
                zip.write(text.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
        }
        return output.toByteArray()
    }

    private fun unzip(bytes: ByteArray): Map<String, String> {
        val result = mutableMapOf<String, String>()
        ZipInputStream(bytes.inputStream()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                result[entry.name] = zip.readBytes().toString(Charsets.UTF_8)
            }
        }
        return result
    }

    private companion object {
        const val NAME = "flareins-debug-backup.zip"
    }

    @Test
    fun `bestMatch prefers the newest of the file and its renamed copies`() {
        val e = { id: String, name: String, t: Long -> SafBackupWriter.Companion.Entry(id, name, t) }
        val entries = listOf(
            e("1", NAME, 100),
            e("2", NAME.removeSuffix(".zip") + " (1).zip", 300),
            e("3", "notes.org", 900),
            e("4", "other-backup.zip", 800),
        )
        assertEquals("2", SafBackupWriter.bestMatch(NAME, entries)?.id)
    }

    @Test
    fun `bestMatch takes the exact name on a tie and ignores look-alikes`() {
        val e = { id: String, name: String, t: Long -> SafBackupWriter.Companion.Entry(id, name, t) }
        val stem = NAME.removeSuffix(".zip")
        assertEquals("1", SafBackupWriter.bestMatch(NAME, listOf(e("2", "$stem (2).zip", 0), e("1", NAME, 0)))?.id)
        assertEquals(null, SafBackupWriter.bestMatch(NAME, listOf(e("5", "$stem (x).zip", 9), e("6", "$stem.zip.bak", 9))))
    }

    private class FakeDocs : BackupDocuments {
        val names = linkedMapOf<String, String>()
        val content = linkedMapOf<String, ByteArray>()
        val modified = linkedMapOf<String, Long>()
        val modes = mutableListOf<String>()
        var finds = 0
        var creates = 0
        var next = 0
        var createName = NAME
        var rejectTruncate = false
        var removeSupported = true
        var createSupported = true
        var failManifestCreate = false

        fun add(id: String, name: String, text: String, lastModified: Long = 0L) {
            names[id] = name
            content[id] = text.toByteArray(Charsets.UTF_8)
            modified[id] = lastModified
        }

        fun texts(): Map<String, String> = content.mapValues { it.value.toString(Charsets.UTF_8) }

        fun vanishAll() {
            names.keys.toList().forEach(::forget)
        }

        private fun forget(id: String) {
            names -= id
            content -= id
            modified -= id
        }

        override suspend fun find(treeUri: String, name: String): String? {
            finds++
            return names.entries.firstOrNull { it.value == name }?.key
        }

        override suspend fun create(treeUri: String, name: String, mime: String): String? {
            if (!createSupported) return null
            if (failManifestCreate && name.startsWith("flareins-manifest-")) return null
            creates++
            val id = "new${next++}"
            names[id] = if (createName == NAME) name else createName
            content[id] = ByteArray(0)
            modified[id] = next.toLong()
            return id
        }

        override suspend fun open(docUri: String, mode: String): OutputStream {
            modes += mode
            if (docUri !in names) throw FileNotFoundException(docUri)
            if (mode == "wt" && rejectTruncate) throw IllegalArgumentException("unsupported mode")
            return object : ByteArrayOutputStream() {
                override fun close() {
                    val written = toByteArray()
                    val old = content.getValue(docUri)
                    // "w" without truncate keeps the old tail, like the providers the plan warns about.
                    val tail = if (size() < old.size) old.copyOfRange(size(), old.size) else ByteArray(0)
                    content[docUri] = if (mode == "w") written + tail else written
                }
            }
        }

        override suspend fun list(treeUri: String): List<SafBackupWriter.Companion.Entry> =
            names.map { (id, name) -> SafBackupWriter.Companion.Entry(id, name, modified[id] ?: 0L) }

        override suspend fun documentUri(treeUri: String, id: String): String = id

        override suspend fun openInput(docUri: String): java.io.InputStream =
            ByteArrayInputStream(content[docUri] ?: throw FileNotFoundException(docUri))

        override suspend fun read(docUri: String): ByteArray =
            content[docUri] ?: throw FileNotFoundException(docUri)

        override suspend fun remove(docUri: String): Boolean {
            if (!removeSupported) return false
            forget(docUri)
            return true
        }
    }
}
