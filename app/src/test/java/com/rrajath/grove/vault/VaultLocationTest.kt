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
        VaultLocation.save(context, SafVaultRoots(root, "primary:Documents/FlareIns/tasks", "primary:Documents/FlareIns/notes"))

        val stored = VaultLocation.load(context)
        assertTrue(stored.isCustom)
        assertEquals(root, stored.root)
        assertEquals("primary:Documents/FlareIns/tasks", stored.tasksDocId)
        assertEquals("primary:Documents/FlareIns/notes", stored.notesDocId)
        assertEquals("FlareIns", SafVault.displayName(root))

        VaultLocation.clear(context)
        val empty = VaultLocation.load(context)
        assertFalse(empty.isCustom)
        assertNull(empty.root)
        assertNull(empty.tasksDocId)
        assertNull(empty.notesDocId)
    }
}
