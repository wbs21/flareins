package com.rrajath.grove.vault

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FlareVaultLayoutTest {

    private val vault = File("/tmp/Vault")
    private val layout = FlareVaultLayout(vault, "FlareIns")

    @Test
    fun `flare roots live under the Obsidian mirror`() {
        assertEquals(File(vault, "FlareIns"), layout.flareRoot)
        assertEquals(File(vault, "FlareIns/tasks"), layout.tasksRoot)
        assertEquals(File(vault, "FlareIns/checkins"), layout.checkinsRoot)
        assertEquals(File(vault, "FlareIns/account"), layout.accountRoot)
        assertEquals(File(vault, "FlareIns/notes"), layout.notesRoot)
        assertEquals(File(vault, "FlareIns/notes/attachments"), layout.attachmentsRoot)
        assertEquals(File(vault, "FlareIns"), layout.backupRoot)
    }

    @Test
    fun `technical directories are excluded at any depth`() {
        assertTrue(VaultScanPolicy.isExcluded(".obsidian/workspace.json"))
        assertTrue(VaultScanPolicy.isExcluded("Projects/.trash/old.md"))
        assertTrue(VaultScanPolicy.isExcluded(".git/HEAD"))
        assertTrue(VaultScanPolicy.isExcluded("FlareIns/.flareins/sync.json"))
        assertTrue(VaultScanPolicy.isExcluded("node_modules/pkg/index.js"))
        assertTrue(VaultScanPolicy.isExcluded(".stfolder/marker"))
    }

    @Test
    fun `os and temporary files are excluded`() {
        assertTrue(VaultScanPolicy.isExcluded(".DS_Store"))
        assertTrue(VaultScanPolicy.isExcluded("Projects/Thumbs.db"))
        assertTrue(VaultScanPolicy.isExcluded("Projects/desktop.ini"))
        assertTrue(VaultScanPolicy.isExcluded("Projects/draft.md.tmp"))
        assertTrue(VaultScanPolicy.isExcluded("Assets/video.mp4.part"))
        assertTrue(VaultScanPolicy.isExcluded("Projects/note.md~"))
    }

    @Test
    fun `exclusions are case insensitive`() {
        assertTrue(VaultScanPolicy.isExcluded(".OBSIDIAN/plugins/x.json"))
        assertTrue(VaultScanPolicy.isExcluded("PROJECTS/THUMBS.DB"))
        assertTrue(VaultScanPolicy.isExcluded("Assets/VIDEO.PART"))
    }

    @Test
    fun `normal user files are not excluded`() {
        assertFalse(VaultScanPolicy.isExcluded("Projects/plan.md"))
        assertFalse(VaultScanPolicy.isExcluded("FlareIns/tasks/tasks.org"))
        assertFalse(VaultScanPolicy.isExcluded("Assets/photo.png"))
        assertFalse(VaultScanPolicy.isExcluded("Daily/2026-12-11.md"))
    }

    @Test
    fun `safe relative paths accept vault content`() {
        assertTrue(VaultScanPolicy.isSafeRelativePath("Projects/plan.md"))
        assertTrue(VaultScanPolicy.isSafeRelativePath("FlareIns/notes/idea.md"))
        assertTrue(VaultScanPolicy.isSafeRelativePath("Assets/图片.png"))
    }

    @Test
    fun `unsafe relative paths are rejected`() {
        assertFalse(VaultScanPolicy.isSafeRelativePath(""))
        assertFalse(VaultScanPolicy.isSafeRelativePath("/etc/passwd"))
        assertFalse(VaultScanPolicy.isSafeRelativePath("Projects/../secret.md"))
        assertFalse(VaultScanPolicy.isSafeRelativePath("Projects//plan.md"))
        assertFalse(VaultScanPolicy.isSafeRelativePath("Projects\\plan.md"))
        assertFalse(VaultScanPolicy.isSafeRelativePath("./plan.md"))
    }
}
