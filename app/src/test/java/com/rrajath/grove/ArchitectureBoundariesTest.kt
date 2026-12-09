package com.rrajath.grove

import com.rrajath.grove.testing.support.appModuleDir
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Guards the FlareIns module split documented in docs/flareins:
 * the note engine/sync modules stay independent of the app, and note UI never
 * reaches into Bloom's task/org UI. These are source-level checks because the
 * dependency direction is what keeps the two data models separable.
 */
class ArchitectureBoundariesTest {

    private val repoRoot: File = appModuleDir.absoluteFile.parentFile

    @Test
    fun `note engine and sync do not depend on the app`() {
        val violations = imports(
            roots = listOf("notes-engine/src/main/java", "notes-sync/src/main/java"),
            forbidden = { it.startsWith("import com.rrajath.grove.") },
        )
        assertTrue("module boundary violations:\n${violations.joinToString("\n")}", violations.isEmpty())
    }

    @Test
    fun `core-org stays independent of the app`() {
        val violations = imports(
            roots = listOf("core-org/src/main/java"),
            forbidden = {
                it.startsWith("import com.rrajath.grove.") &&
                    !it.startsWith("import com.rrajath.grove.coreorg.")
            },
        )
        assertTrue("core-org boundary violations:\n${violations.joinToString("\n")}", violations.isEmpty())
    }

    @Test
    fun `library modules do not depend on app-only code`() {
        val modules = listOf(
            "notes-engine", "notes-sync", "core-org", "core-model", "core-data",
            "core-ui", "attach", "attach-ui", "org-editor-ui", "task-editor", "feature-capture",
            "feature-notes", "feature-agenda", "feature-widget", "feature-checkin", "feature-account",
        )
        val violations = imports(
            roots = modules.map { "$it/src/main/java" },
            forbidden = {
                it.startsWith("import com.rrajath.grove.GroveApplication") ||
                    it.startsWith("import com.rrajath.grove.MainActivity") ||
                    it.startsWith("import com.rrajath.grove.settings.SettingsRepository") ||
                    it.startsWith("import com.rrajath.grove.clock.ClockService") ||
                    it.startsWith("import com.rrajath.grove.capturefeature.capture.TemplatesRepository") ||
                    it.startsWith("import com.rrajath.grove.data.FavoritesRepository") ||
                    // No library module may reach into :app's `com.rrajath.grove.ui` tree.
                    // Shared UI lives in module-prefixed packages (coreui/attachui/orgeditorui).
                    it.startsWith("import com.rrajath.grove.ui.")
            },
        )
        assertTrue("library->app dependency violations:\n${violations.joinToString("\n")}", violations.isEmpty())
    }

    @Test
    fun `note UI does not depend on Bloom task and org UI`() {
        // Notes now live in :feature-notes. They share the text-editor chrome
        // (toolbar/highlight helpers) with the org editor, but must not reach
        // into Bloom's org document/task or agenda UI.
        val sharedEditorChrome = setOf(
            "import com.rrajath.grove.orgeditorui.ui.editor.EditorToolbar",
            "import com.rrajath.grove.orgeditorui.ui.editor.SuggestionSlotHeight",
            "import com.rrajath.grove.orgeditorui.ui.editor.currentLineHighlight",
        )
        val violations = imports(
            roots = listOf("feature-notes/src/main/java"),
            forbidden = {
                it.startsWith("import com.rrajath.grove.org.") ||
                    it.startsWith("import com.rrajath.grove.coreorg.org.") ||
                    it.startsWith("import com.rrajath.grove.ui.agenda.") ||
                    it.startsWith("import com.rrajath.grove.agendafeature.ui.agenda.") ||
                    (it.startsWith("import com.rrajath.grove.orgeditorui.ui.") && it !in sharedEditorChrome)
            },
        )
        assertTrue("notes UI boundary violations:\n${violations.joinToString("\n")}", violations.isEmpty())
    }

    private fun imports(roots: List<String>, forbidden: (String) -> Boolean): List<String> {
        val out = mutableListOf<String>()
        for (rootPath in roots) {
            val root = File(repoRoot, rootPath)
            root.walkTopDown()
                .filter { it.isFile && it.extension == "kt" }
                .forEach { file ->
                    file.useLines { lines ->
                        lines.forEachIndexed { index, raw ->
                            val line = raw.trim()
                            if (line.startsWith("import ") && forbidden(line)) {
                                out += "${file.relativeTo(repoRoot)}:${index + 1}: $line"
                            }
                        }
                    }
                }
        }
        return out
    }
}
