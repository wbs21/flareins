package com.rrajath.grove.settings.backup

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class BackupCatalogTest {

    private val tree = "content://tree/backup"
    private val point = BackupPoint("id", "flareins-manifest-20261211-120000.json", BackupPointKind.INCREMENTAL, 100)

    @Test
    fun `points are newest first`() = runBlocking {
        val catalog = BackupCatalog(FakeWriter())
        val result = catalog.points(tree)
        assertEquals(listOf("new", "old"), result.map { it.id })
    }

    @Test
    fun `prepare counts files and keeps a temporary archive`() = runBlocking {
        val dir = File(System.getProperty("java.io.tmpdir"), "catalog-${System.nanoTime()}")
        val plan = BackupCatalog(FakeWriter()).prepare(tree, point, dir)

        assertTrue(plan.complete)
        assertEquals(1, plan.tasks)
        assertEquals(1, plan.checkins)
        assertEquals(1, plan.account)
        assertEquals(1, plan.notes)
        assertTrue(plan.archive.isFile)
        plan.archive.delete()
        dir.deleteRecursively()
        Unit
    }

    @Test
    fun `an empty archive is not a complete restore point`() = runBlocking {
        val dir = File(System.getProperty("java.io.tmpdir"), "catalog-empty-${System.nanoTime()}")
        val plan = BackupCatalog(FakeWriter(empty = true)).prepare(tree, point, dir)

        assertFalse(plan.complete)
        assertFalse(plan.archive.exists())
        dir.deleteRecursively()
        Unit
    }

    private class FakeWriter(private val empty: Boolean = false) : BackupWriter {
        override suspend fun write(treeUri: String, bytes: ByteArray): Result<Unit> = Result.success(Unit)
        override suspend fun exists(treeUri: String): Boolean = true
        override suspend fun points(treeUri: String): List<BackupPoint> = listOf(
            BackupPoint("old", "flareins-full-20260101-000000.zip", BackupPointKind.FULL, 10),
            BackupPoint("new", "flareins-manifest-20261211-120000.json", BackupPointKind.INCREMENTAL, 20),
        )
        override suspend fun copyPointTo(treeUri: String, point: BackupPoint, output: OutputStream): Boolean {
            if (empty) {
                ZipOutputStream(output).use { }
            } else {
                ZipOutputStream(output).use { zip ->
                    listOf("tasks/a.org", "checkins/a.org", "account/account.org", "notes/a.md").forEach { path ->
                        zip.putNextEntry(ZipEntry(path))
                        zip.write("x".toByteArray())
                        zip.closeEntry()
                    }
                }
            }
            return true
        }
    }
}
