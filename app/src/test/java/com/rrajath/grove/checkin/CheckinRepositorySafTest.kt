package com.rrajath.grove.checkin

import androidx.test.core.app.ApplicationProvider
import com.rrajath.grove.GroveApplication
import com.rrajath.grove.checkinfeature.checkin.CheckinRepository
import com.rrajath.grove.testing.TestGroveApplication
import com.rrajath.grove.vault.FakeDocumentsProvider
import com.rrajath.grove.vault.SafFileStore
import com.rrajath.grove.vault.SafVault
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = TestGroveApplication::class, sdk = [34])
class CheckinRepositorySafTest {

    @Test
    fun `first project creates a file in SAF`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<GroveApplication>()
        val root = File(context.cacheDir, "saf-checkin-repo-${System.nanoTime()}").apply { mkdirs() }
        FakeDocumentsProvider.install(root)
        try {
            val roots = SafVault.prepare(context, FakeDocumentsProvider.treeUri(), "FlareIns")!!
            val store = SafFileStore(
                context = context,
                treeUri = roots.root,
                rootDocIdOverride = roots.checkinsDocId,
                skipAttachShards = false,
            )
            val repo = CheckinRepository(store)

            val name = repo.create("Reading", "")

            assertEquals("Reading.org", name)
            assertTrue(File(root, "FlareIns/checkins/Reading.org").isFile)
            assertEquals(listOf(name), repo.list().map { it.fileName })
        } finally {
            root.deleteRecursively()
        }
    }
}
