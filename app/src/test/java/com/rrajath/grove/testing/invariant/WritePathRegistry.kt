package com.rrajath.grove.testing.invariant

/**
 * One production file that writes the vault, and what covers its writes.
 *
 * @property file path under `com/rrajath/grove/`, as [WritePathRegistryTest] reports it.
 * @property calls number of vault write calls in the file; the guard fails when it changes.
 * @property harness names of [WritePaths] entries that run this file's writes over the corpus.
 * @property tests simple names of test classes (lock, race, lifecycle) that cover the writes.
 * @property exempt why no harness path or test is needed, when that is the honest answer.
 */
data class WriteSite(
    val file: String,
    val calls: Int,
    val harness: List<String> = emptyList(),
    val tests: List<String> = emptyList(),
    val exempt: String? = null,
)

/** Checked by [WritePathRegistryTest]. Keep sorted by [WriteSite.file]. */
object WritePathRegistry {
    val entries: List<WriteSite> = listOf(
        WriteSite(
            "account/AccountRepository.kt", calls = 2,
            tests = listOf("AccountRepositoryTest"),
        ),
        WriteSite(
            "attach/AttachmentCopyManager.kt", calls = 1,
            harness = listOf("attach: links and ID into a heading", "attach: links and ID into the file"),
            tests = listOf("AttachmentCopyManagerTest"),
        ),
        WriteSite(
            "attach/AttachmentFiles.kt", calls = 5,
            tests = listOf("AttachmentFilesTest"),
            exempt = "deleteDir/moveDir on attachment directories only; they hold no .org files",
        ),
        WriteSite(
            "attach/AttachmentLifecycle.kt", calls = 4,
            tests = listOf("AttachmentLifecycleTest"),
            exempt = "deleteDir/moveDir on attachment directories only; they hold no .org files",
        ),
        WriteSite(
            "checkin/CheckinRepository.kt", calls = 8,
            tests = listOf("CheckinRepositoryTest"),
        ),
        WriteSite(
            "clock/ClockService.kt", calls = 1,
            harness = listOf("clock: in", "clock: in then out", "clock: in then cancel restores the file"),
            tests = listOf("ClockServiceIntegrationTest", "ConcurrentWritersTest", "ClockProcessDeathTest"),
        ),
        WriteSite(
            "reminders/ReminderComplete.kt", calls = 1,
            harness = listOf("state: mark done", "repeater: advance planning"),
            tests = listOf("ConcurrentWritersTest", "ExternalWriterTest"),
        ),
        WriteSite(
            "sync/SyncManager.kt", calls = 6,
            tests = listOf("SyncManagerRoundTripTest", "SyncConflictsTest"),
        ),
        WriteSite(
            "ui/AppViewModel.kt", calls = 2,
            tests = listOf("AppViewModelIntegrationTest"),
        ),
        WriteSite(
            "ui/agenda/AgendaViewModel.kt", calls = 8,
            harness = listOf("state: next keyword", "state: mark done", "repeater: advance planning"),
            tests = listOf("AgendaViewModelIntegrationTest"),
        ),
        WriteSite(
            "ui/reminders/RescheduleActivity.kt", calls = 1,
            harness = listOf("planning: set scheduled, deadline and an event"),
            tests = listOf("ActivityWritersTest"),
        ),
        WriteSite(
            "ui/search/SearchViewModel.kt", calls = 4,
            harness = listOf("state: next keyword", "state: mark done"),
            tests = listOf("SearchViewModelIntegrationTest"),
        ),
        WriteSite(
            "ui/editor/EditorAttachmentArchiveOps.kt", calls = 2,
            tests = listOf("EditorViewModelIntegrationTest"),
        ),
        WriteSite(
            "ui/editor/EditorBufferSessionOps.kt", calls = 3,
            harness = listOf("state: next keyword", "state: done with auto-archive to another file"),
            tests = listOf("EditorViewModelIntegrationTest"),
        ),
        WriteSite(
            "ui/editor/EditorSaveOps.kt", calls = 2,
            harness = listOf(
                "editor: save an unchanged subtree", "editor: save an edited subtree",
                "editor: save unchanged heading drawers", "editor: save unchanged file regions",
                "editor: save the whole file unchanged",
            ),
            tests = listOf("EditorViewModelIntegrationTest", "ConcurrentWritersTest", "ExternalWriterTest", "EditorProcessDeathTest"),
        ),
        WriteSite(
            "ui/vault/DocumentBulkOps.kt", calls = 1,
            harness = listOf("state: bulk done on every heading"),
            tests = listOf("DocumentViewModelIntegrationTest"),
        ),
        WriteSite(
            "ui/vault/DocumentMetadataOps.kt", calls = 1,
            harness = listOf("state: mark done", "state: done with auto-archive to another file"),
            tests = listOf("DocumentViewModelIntegrationTest"),
        ),
        WriteSite(
            "ui/vault/DocumentRefileOps.kt", calls = 3,
            harness = listOf("refile: within the file", "refile: to another file"),
            tests = listOf("DocumentViewModelIntegrationTest"),
        ),
        WriteSite(
            "ui/vault/DocumentStructureOps.kt", calls = 1,
            tests = listOf("DocumentViewModelIntegrationTest"),
        ),
        WriteSite(
            "ui/vault/DocumentViewModel.kt", calls = 1,
            harness = listOf(
                "subtree: delete", "subtree: move up", "subtree: move down", "subtree: promote", "subtree: demote",
                "refile: within the file", "refile: to another file", "note: new child", "note: sibling above",
                "note: sibling below", "note: new top-level",
            ),
            tests = listOf(
                "DocumentViewModelIntegrationTest", "ConcurrentWritersTest", "ExternalWriterTest",
            ),
        ),
        WriteSite(
            "vault/AutoArchive.kt", calls = 2,
            harness = listOf("state: done with auto-archive to another file"),
            tests = listOf("AutoArchiveTest"),
        ),
        WriteSite(
            "vault/VaultBackup.kt", calls = 2,
            tests = listOf("VaultBackupTest"),
            exempt = "backup restore writes whole task files through FileStore, not the Org editor",
        ),
        WriteSite(
            "vault/SafNoteVaultBackend.kt", calls = 3,
            exempt = "SAF-backed notes engine backend; engine calls are serialized by the engine lock",
        ),
        WriteSite(
            "vault/UndoRestore.kt", calls = 1,
            tests = listOf("UndoRestoreTest"),
        ),
        WriteSite(
            "ui/WidgetLedgerMutation.kt", calls = 4,
            harness = listOf(
                "state: mark done",
                "state: done with auto-archive to another file",
                "repeater: advance planning",
            ),
            tests = listOf("ConcurrentWritersTest", "ExternalWriterTest"),
        ),
        WriteSite(
            "widget/WidgetQuickAddActivity.kt", calls = 2,
            harness = listOf("quick add: under a heading (widget)"),
            tests = listOf("ComposeQuickAddTest", "ActivityWritersTest"),
        ),
    )
}
