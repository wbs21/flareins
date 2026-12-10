package com.rrajath.grove.vault

import com.rrajath.grove.testing.FakeFileStore
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import com.rrajath.grove.coreorg.vault.UndoFile
import com.rrajath.grove.coreorg.vault.Vault
import com.rrajath.grove.coreorg.vault.restoreUnchanged
import com.rrajath.grove.coreorg.vault.undoFilesNow

class UndoRestoreTest {

    private val store = FakeFileStore(mapOf("a.org" to "* A after\n", "b.org" to "* B after\n"))
    private val vault = Vault(store)

    @Test
    fun `restores every file while each still holds what the action wrote`() = runTest {
        val restored = vault.restoreUnchanged(
            listOf(UndoFile("a.org", "* A before\n", "* A after\n"), UndoFile("b.org", "* B before\n", "* B after\n")),
        )

        assertTrue(restored)
        assertEquals("* A before\n", store.read("a.org"))
        assertEquals("* B before\n", store.read("b.org"))
    }

    @Test
    fun `writes nothing when any one file changed since`() = runTest {
        store.write("b.org", "* B after\n* Added by sync\n")

        val restored = vault.restoreUnchanged(
            listOf(UndoFile("a.org", "* A before\n", "* A after\n"), UndoFile("b.org", "* B before\n", "* B after\n")),
        )

        assertFalse(restored)
        assertEquals("all or nothing", "* A after\n", store.read("a.org"))
        assertEquals("* B after\n* Added by sync\n", store.read("b.org"))
    }

    @Test
    fun `undoFilesNow stamps each file with its current text`() = runTest {
        val files = vault.undoFilesNow(listOf("a.org" to "* A before\n", "gone.org" to "x"))

        assertEquals(UndoFile("a.org", "* A before\n", "* A after\n"), files[0])
        assertEquals(UndoFile("gone.org", "x", null), files[1])
    }
}
