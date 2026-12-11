package com.rrajath.grove.coreorg.vault

import com.rrajath.grove.coreorg.vault.VaultChange
import com.rrajath.grove.coreorg.vault.JvmFileStore
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class VaultChangeEventTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun `mutations report committed changes in order`() = runTest {
        val events = mutableListOf<VaultChange>()
        val vault = Vault(
            JvmFileStore(tmp.root),
            onChange = { change -> events += change },
        )

        vault.createNotebook("work")
        vault.save("work.org", "* Work\n")
        vault.renameNotebook("work.org", "home.org")
        vault.deleteNotebook("home.org")

        assertEquals(
            listOf(
                VaultChange.Created::class.java,
                VaultChange.Updated::class.java,
                VaultChange.Deleted::class.java,
                VaultChange.Created::class.java,
                VaultChange.Deleted::class.java,
            ),
            events.map { it::class.java },
        )
        assertEquals("work.org", (events[0] as VaultChange.Created).path)
        assertEquals("work.org", (events[1] as VaultChange.Updated).path)
        assertEquals("work.org", (events[2] as VaultChange.Deleted).path)
        assertEquals("home.org", (events[3] as VaultChange.Created).path)
        assertEquals("home.org", (events[4] as VaultChange.Deleted).path)
    }
}
