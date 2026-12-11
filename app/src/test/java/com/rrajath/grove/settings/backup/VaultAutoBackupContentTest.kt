package com.rrajath.grove.settings.backup

import com.flareins.engine.Engine
import com.flareins.record.AccountOrg
import com.flareins.record.AccountRecord
import com.flareins.record.CheckinOrg
import com.flareins.record.CheckinProject
import com.rrajath.grove.coreorg.vault.FileStore
import com.rrajath.grove.coreorg.vault.JvmFileStore
import com.rrajath.grove.testing.TestGroveApplication
import java.io.ByteArrayInputStream
import java.io.File
import java.time.LocalDate
import java.util.zip.ZipInputStream
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = TestGroveApplication::class, sdk = [34])
class VaultAutoBackupContentTest {

    @Test
    fun `encodes the same full-vault contents as the manual everything backup`() = runBlocking {
        val root = File(System.getProperty("java.io.tmpdir"), "flareins-auto-backup-${System.nanoTime()}")
            .apply { mkdirs() }
        val engine = Engine(File(root, "notes"), File(root, "index/notes.sqlite"))
        try {
            val tasksRoot = File(root, "tasks").apply { mkdirs() }
            File(tasksRoot, "inbox.org").writeText("* TODO buy milk\n")
            val checkins = JvmFileStore(File(root, "checkins").apply { mkdirs() })
            checkins.write(
                "reading.org",
                CheckinOrg.render(
                    CheckinProject(
                        fileName = "reading.org",
                        title = "Reading",
                        description = "",
                        order = 1,
                        archived = false,
                        dates = listOf(LocalDate.of(2026, 12, 8)),
                    ),
                ),
            )
            val account = JvmFileStore(File(root, "account").apply { mkdirs() })
            account.write(
                "account.org",
                AccountOrg.render(
                    listOf(AccountRecord("a1b2c3d4", LocalDate.of(2026, 12, 8), 1250, "早餐")),
                ),
            )
            engine.createNote("hello.md", "# Hello\nbody")

            val content = VaultAutoBackupContent(
                tasks = MutableStateFlow<FileStore?>(JvmFileStore(tasksRoot)),
                checkins = MutableStateFlow<FileStore?>(checkins),
                account = MutableStateFlow<FileStore?>(account),
                notes = { engine },
            )
            val encoded = content.encode()!!
            val bytes = encoded.bytes

            val entries = mutableMapOf<String, String>()
            ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    entries[entry.name] = zip.readBytes().toString(Charsets.UTF_8)
                }
            }
            assertEquals("* TODO buy milk\n", entries["tasks/inbox.org"])
            assertTrue(entries.containsKey("checkins/reading.org"))
            assertTrue(entries.containsKey("account/account.org"))
            assertEquals("# Hello\nbody", entries["notes/hello.md"])
            assertTrue(entries.getValue("backup-manifest.json").contains("flareins-vault-backup"))

            val streamed = mutableMapOf<String, String>()
            assertTrue(content.streamEntries { path, entryBytes ->
                streamed[path] = entryBytes.toString(Charsets.UTF_8)
            })
            assertEquals(
                entries.filterKeys { it != "backup-manifest.json" },
                streamed,
            )

            Thread.sleep(5)
            val second = content.encode()!!
            assertEquals("manifest timestamp must not change the signature", encoded.signature, second.signature)

            File(tasksRoot, "later.org").writeText("* TODO later\n")
            val changed = content.encode()!!
            assertNotEquals(encoded.signature, changed.signature)
        } finally {
            engine.close()
            root.deleteRecursively()
        }
    }

    @Test
    fun `returns null until every vault store is ready`() = runBlocking {
        val content = VaultAutoBackupContent(
            tasks = MutableStateFlow<FileStore?>(null),
            checkins = MutableStateFlow<FileStore?>(null),
            account = MutableStateFlow<FileStore?>(null),
            notes = { error("notes must not be opened before the stores are ready") },
        )
        assertNull(content.encode())
    }
}
