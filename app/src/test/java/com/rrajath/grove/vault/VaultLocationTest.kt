package com.rrajath.grove.vault

import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.rrajath.grove.GroveApplication
import com.rrajath.grove.testing.TestGroveApplication
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = TestGroveApplication::class, sdk = [34])
class VaultLocationTest {

    private val context = ApplicationProvider.getApplicationContext<GroveApplication>()

    @Test
    fun `saved SAF roots survive and clear`() {
        VaultLocation.clear(context)
        val root = Uri.parse(
            "content://com.android.externalstorage.documents/tree/primary%3ADocuments%2FFlareIns",
        )
        VaultLocation.save(
            context,
            SafVaultRoots(
                root = root,
                flareDocId = "primary:Documents/FlareIns",
                tasksDocId = "primary:Documents/FlareIns/tasks",
                notesDocId = "primary:Documents/FlareIns/notes",
                checkinsDocId = "primary:Documents/FlareIns/checkins",
                accountDocId = "primary:Documents/FlareIns/account",
            ),
        )

        val stored = VaultLocation.load(context)
        assertTrue(stored.isCustom)
        assertEquals(root, stored.root)
        assertEquals("primary:Documents/FlareIns", stored.flareDocId)
        assertEquals("primary:Documents/FlareIns/tasks", stored.tasksDocId)
        assertEquals("primary:Documents/FlareIns/notes", stored.notesDocId)
        assertEquals("primary:Documents/FlareIns/checkins", stored.checkinsDocId)
        assertEquals("primary:Documents/FlareIns/account", stored.accountDocId)
        assertEquals("FlareIns", SafVault.displayName(root))
        assertEquals("Documents/FlareIns", SafVault.displayPath(root))

        VaultLocation.saveCheckinsDocId(context, "primary:Documents/FlareIns/checkins2")
        VaultLocation.saveAccountDocId(context, "primary:Documents/FlareIns/account2")
        assertEquals("primary:Documents/FlareIns/checkins2", VaultLocation.load(context).checkinsDocId)
        assertEquals("primary:Documents/FlareIns/account2", VaultLocation.load(context).accountDocId)

        VaultLocation.save(
            context,
            SafVaultRoots(
                root = root,
                flareDocId = "primary:Documents/FlareIns",
                tasksDocId = "primary:Documents/FlareIns/tasks",
                notesDocId = "primary:Documents/FlareIns/notes",
            ),
        )
        val legacy = VaultLocation.load(context)
        assertTrue(legacy.isCustom)
        assertNull(legacy.checkinsDocId)
        assertNull(legacy.accountDocId)

        VaultLocation.clear(context)
        val empty = VaultLocation.load(context)
        assertFalse(empty.isCustom)
        assertNull(empty.root)
        assertNull(empty.flareDocId)
        assertNull(empty.tasksDocId)
        assertNull(empty.notesDocId)
        assertNull(empty.checkinsDocId)
        assertNull(empty.accountDocId)
    }
}
