package com.rrajath.grove.attach

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * App code takes its [AttachConfig] from [AttachConfigSource], never from a
 * literal: a resolver built with Emacs's defaults would put files in `data/`
 * while the user's `org-attach-id-dir` says otherwise. Resolvers, lookups,
 * lifecycles and owner resolution have no config default for the compiler to
 * fill in; this test catches the remaining way in, naming a config directly.
 */
class NoDefaultAttachConfigTest {

    private val repoDir: File =
        File("app").takeIf { File(it, "src/main").isDirectory }?.parentFile ?: File("..")

    private val appDir: File = File(repoDir, "app")
    private val attachDir: File = File(repoDir, "attach")

    private val literal = Regex("""\bAttachConfig\.Default\b|\bAttachConfig\s*\(""")

    /** Files allowed to name a config, keyed by path under `src/main/java/com/rrajath/grove/`. */
    private val allowed = mapOf(
        "attachlib/attach/AttachConfig.kt" to "defines it",
        "attachlib/attach/AttachConfigSource.kt" to "the stand-in before settings load",
        "ui/editor/AttachControllerApp.kt" to "fallback with no app (previews), where no store resolves anything",
    )

    @Test
    fun `app code never names an attach config directly`() {
        val roots = listOf(appDir, attachDir).map { File(it, "src/main/java/com/rrajath/grove") }
        roots.forEach { assertTrue("source root not found: $it", it.isDirectory) }
        val hits = roots.flatMap { root ->
            root.walkTopDown()
                .filter { it.isFile && it.extension == "kt" }
                .filter { it.relativeTo(root).invariantSeparatorsPath !in allowed }
                .flatMap { file ->
                    file.readLines().mapIndexedNotNull { i, line ->
                        val module = if (file.startsWith(attachDir)) attachDir else appDir
                        "${file.relativeTo(module)}:${i + 1}: ${line.trim()}".takeIf { literal.containsMatchIn(line) }
                    }
                }
                .toList()
        }
        assertTrue(
            "Attach config named directly; take it from GroveApplication.attachConfigSource.current():\n" +
                hits.joinToString("\n"),
            hits.isEmpty(),
        )
    }

    @Test
    fun `allowlisted files exist`() {
        val roots = listOf(appDir, attachDir).map { File(it, "src/main/java/com/rrajath/grove") }
        val missing = allowed.keys.filterNot { key -> roots.any { File(it, key).isFile } }
        assertTrue("Stale allowlist entries: $missing", missing.isEmpty())
    }
}
