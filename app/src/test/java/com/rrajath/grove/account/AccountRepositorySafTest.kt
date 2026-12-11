package com.rrajath.grove.account

import androidx.test.core.app.ApplicationProvider
import com.rrajath.grove.GroveApplication
import com.rrajath.grove.accountfeature.account.AccountRepository
import com.rrajath.grove.testing.TestGroveApplication
import com.rrajath.grove.vault.FakeDocumentsProvider
import com.rrajath.grove.vault.SafFileStore
import com.rrajath.grove.vault.SafVault
import java.io.File
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = TestGroveApplication::class, sdk = [34])
class AccountRepositorySafTest {

    @Test
    fun `first record creates the account file in SAF`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<GroveApplication>()
        val root = File(context.cacheDir, "saf-account-repo-${System.nanoTime()}").apply { mkdirs() }
        FakeDocumentsProvider.install(root)
        try {
            val roots = SafVault.prepare(context, FakeDocumentsProvider.treeUri(), "FlareIns")!!
            val store = SafFileStore(
                context = context,
                treeUri = roots.root,
                rootDocIdOverride = roots.accountDocId,
                skipAttachShards = false,
            )
            val repo = AccountRepository(store)

            repo.add(LocalDate.of(2026, 12, 8), 314, "早餐")

            assertTrue(File(root, "FlareIns/account/account.org").isFile)
            assertEquals(1, repo.load().size)
        } finally {
            root.deleteRecursively()
        }
    }
}
