package com.rrajath.grove

import com.rrajath.grove.testing.support.appModuleDir
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Guards the FlareIns module split documented in docs/flareins:
 * the note engine/sync modules stay independent of the app, and note UI never
 * reaches into FlareIns' task/org UI. These are source-level checks because the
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
            "core-ui", "attach", "attach-ui", "org-editor-ui", "task-editor",
            "feature-notes", "feature-agenda", "feature-widget", "feature-checkin", "feature-account",
        )
        val violations = imports(
            roots = modules.map { "$it/src/main/java" },
            forbidden = {
                it.startsWith("import com.rrajath.grove.GroveApplication") ||
                    it.startsWith("import com.rrajath.grove.MainActivity") ||
                    it.startsWith("import com.rrajath.grove.settings.SettingsRepository") ||
                    it.startsWith("import com.rrajath.grove.clock.ClockService") ||
                    // No library module may reach into :app's `com.rrajath.grove.ui` tree.
                    // Shared UI lives in module-prefixed packages (coreui/attachui/orgeditorui).
                    it.startsWith("import com.rrajath.grove.ui.")
            },
        )
        assertTrue("library->app dependency violations:\n${violations.joinToString("\n")}", violations.isEmpty())
    }

    @Test
    fun `note UI does not depend on FlareIns task and org UI`() {
        // Notes now live in :feature-notes. Shared editor chrome is in :core-ui;
        // notes must not reach into FlareIns' org/task or agenda UI.
        val violations = imports(
            roots = listOf("feature-notes/src/main/java"),
            forbidden = {
                it.startsWith("import com.rrajath.grove.org.") ||
                    it.startsWith("import com.rrajath.grove.coreorg.org.") ||
                    it.startsWith("import com.rrajath.grove.ui.agenda.") ||
                    it.startsWith("import com.rrajath.grove.agendafeature.ui.agenda.") ||
                    it.startsWith("import com.rrajath.grove.orgeditorui.ui.")
            },
        )
        assertTrue("notes UI boundary violations:\n${violations.joinToString("\n")}", violations.isEmpty())
    }


    @Test
    fun `core-org main sources are free of Android platform types`() {
        val violations = imports(
            roots = listOf("core-org/src/main/java"),
            forbidden = { it.startsWith("import android.") || it.startsWith("import androidx.") },
        )
        assertTrue(
            "core-org must stay platform-neutral (no android./androidx. imports):\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    @Test
    fun `blocking coroutine bridges stay in the vault adapters`() {
        // runBlocking is only acceptable at the sync<->suspend seam (the SAF
        // backend and the reentrant vault gate) and in the clipboard bridge.
        // It must never appear in UI or ViewModel code.
        val allowed = setOf("SafNoteVaultBackend.kt", "VaultGate.kt", "LinkClipboard.kt")
        val roots = listOf(
            "app/src/main/java", "core-model/src/main/java", "core-org/src/main/java",
            "core-ui/src/main/java", "org-editor-ui/src/main/java", "task-editor/src/main/java",
            "attach/src/main/java", "attach-ui/src/main/java", "notes-engine/src/main/java",
            "notes-sync/src/main/java",
        )
        val violations = mutableListOf<String>()
        for (root in roots) {
            val dir = File(repoRoot, root)
            if (!dir.isDirectory) continue
            dir.walkTopDown()
                .filter { it.isFile && it.extension == "kt" }
                .forEach { file ->
                    if ("runBlocking" in file.readText() && file.name !in allowed) {
                        violations += file.relativeTo(repoRoot).path
                    }
                }
        }
        assertTrue(
            "runBlocking outside the allowlisted bridges:\n${violations.joinToString("\n")}",
            violations.isEmpty(),
        )
    }

    // --- Gradle dependency direction -------------------------------------

    private fun projectDependencies(module: String): Set<String> {
        val buildFile = File(repoRoot, "$module/build.gradle.kts")
        if (!buildFile.isFile) return emptySet()
        return Regex("""project\((?:path\s*=\s*)?"(:[A-Za-z0-9_-]+)"\)""")
            .findAll(buildFile.readText())
            .map { it.groupValues[1] }
            .toSet()
    }

    private fun assertNoDependencies(module: String, forbidden: Set<String>, reason: String) {
        val deps = projectDependencies(module)
        val violations = deps.intersect(forbidden)
        assertTrue(
            "$module must not depend on $forbidden ($reason), found $violations",
            violations.isEmpty(),
        )
    }

    @Test
    fun `feature modules never depend on each other`() {
        val features = listOf("feature-notes", "feature-agenda", "feature-widget", "feature-checkin", "feature-account")
        for (feature in features) {
            assertNoDependencies(feature, features.toSet() - feature, "features compose through :app hosts")
        }
    }

    @Test
    fun `feature-widget avoids agenda, task editor and core-data`() {
        assertNoDependencies(
            "feature-widget",
            setOf(":feature-agenda", ":task-editor", ":core-data"),
            "the widget talks to :app through WidgetHost",
        )
    }

    @Test
    fun `editor and agenda modules never depend on core-data`() {
        for (module in listOf("task-editor", "org-editor-ui", "core-agenda", "core-ui", "attach", "attach-ui")) {
            assertNoDependencies(module, setOf(":core-data"), "Room stays behind :app adapters")
        }
    }

    @Test
    fun `core modules keep pointing at lower layers only`() {
        val features = listOf("feature-notes", "feature-agenda", "feature-widget", "feature-checkin", "feature-account").toSet()
        assertNoDependencies("core-agenda", features + ":core-data", "core-agenda is a shared model layer")
        assertNoDependencies("core-model", features + ":core-data" + ":core-agenda" + ":core-ui", "core-model is the bottom layer")
        assertNoDependencies(
            "core-org",
            features + ":core-data" + ":core-agenda" + ":core-model" + ":core-ui",
            "core-org is the bottom domain layer",
        )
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
