package com.flareins.engine

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VaultPathPolicyTest {

    @Test
    fun `technical directories are excluded at any depth`() {
        assertTrue(VaultPathPolicy.isExcluded(".obsidian/workspace.json"))
        assertTrue(VaultPathPolicy.isExcluded("Projects/.trash/old.md"))
        assertTrue(VaultPathPolicy.isExcluded(".git/HEAD"))
        assertTrue(VaultPathPolicy.isExcluded("FlareIns/.flareins/sync.json"))
        assertTrue(VaultPathPolicy.isExcluded("node_modules/pkg/index.js"))
        assertTrue(VaultPathPolicy.isExcluded(".stfolder/marker"))
    }

    @Test
    fun `os and temporary files are excluded`() {
        assertTrue(VaultPathPolicy.isExcluded(".DS_Store"))
        assertTrue(VaultPathPolicy.isExcluded("Projects/Thumbs.db"))
        assertTrue(VaultPathPolicy.isExcluded("Projects/desktop.ini"))
        assertTrue(VaultPathPolicy.isExcluded("Projects/draft.md.tmp"))
        assertTrue(VaultPathPolicy.isExcluded("Assets/video.mp4.part"))
        assertTrue(VaultPathPolicy.isExcluded("Projects/note.md~"))
    }

    @Test
    fun `ordinary vault content is syncable`() {
        assertTrue(VaultPathPolicy.isSyncable("Projects/plan.md"))
        assertTrue(VaultPathPolicy.isSyncable("FlareIns/tasks/inbox.org"))
        assertTrue(VaultPathPolicy.isSyncable("Assets/photo.png"))
        assertTrue(VaultPathPolicy.isSyncable("Daily/2026-12-11.md"))
        assertFalse(VaultPathPolicy.isSyncable("Projects/../../secret.md"))
        assertFalse(VaultPathPolicy.isSyncable(".obsidian/workspace.json"))
    }

    @Test
    fun `markdown detection is case insensitive`() {
        assertTrue(VaultPathPolicy.isMarkdown("Daily/2026-12-11.MD"))
        assertFalse(VaultPathPolicy.isMarkdown("FlareIns/tasks/inbox.org"))
        assertFalse(VaultPathPolicy.isMarkdown("Assets/photo.png"))
        assertTrue(VaultPathPolicy.isText("FlareIns/tasks/sync-tombstones.json"))
    }
}
