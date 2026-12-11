package com.rrajath.grove.notes

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.flareins.engine.Engine
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [34])
class BuiltInNotesTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private lateinit var engine: Engine

    private val notesDir = "FlareIns/notes"
    private val guidePath = "$notesDir/Obsidian-同步指南.md"

    @Before
    fun setUp() {
        context.getSharedPreferences("flareins_builtin_notes", Context.MODE_PRIVATE)
            .edit().clear().commit()
        engine = Engine(
            vaultRoot = tmp.newFolder("vault"),
            indexFile = File(tmp.root, "index.sqlite"),
            deviceName = "test",
        )
    }

    @After
    fun tearDown() {
        engine.close()
    }

    @Test
    fun `seeds the guide and its images once`() = runBlocking {
        BuiltInNotes.ensureGuide(context, engine, notesDir)

        assertTrue(engine.vault.exists(guidePath))
        assertTrue(engine.vault.read(guidePath).contains("![](attachments/flareins-guide/01-overview.png)"))
        for (name in listOf(
            "01-overview.png",
            "02-install-plugin.png",
            "03-pairing.png",
            "04-sync.png",
        )) {
            assertTrue("missing $name", engine.vault.exists("$notesDir/attachments/flareins-guide/$name"))
        }

        engine.updateNote(guidePath, "my edited guide")
        BuiltInNotes.ensureGuide(context, engine, notesDir)

        assertTrue(engine.vault.read(guidePath) == "my edited guide")
    }
}
