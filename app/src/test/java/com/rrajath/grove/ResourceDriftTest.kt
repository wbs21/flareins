package com.rrajath.grove

import com.rrajath.grove.testing.support.appModuleDir
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Guards the resources that intentionally exist in more than one module while the
 * extraction settles. A duplicated string/plural must keep identical values in
 * every locale; otherwise one module drifts from the other and the same UI reads
 * differently depending on which module rendered it.
 *
 * Additive-only: it does not require keys to be duplicated, it only checks that
 * existing duplicates agree.
 */
class ResourceDriftTest {

    private val modules = listOf(
        "app", "core-org", "core-model", "core-data", "core-ui",
        "attach", "attach-ui", "org-editor-ui", "task-editor", "feature-capture",
        "feature-notes", "feature-agenda", "feature-widget", "feature-checkin", "feature-account",
    )
    private val repoRoot = appModuleDir.canonicalFile.parentFile

    private data class Entry(val kind: String, val name: String, val value: String)

    private fun resourceRoot(module: String): File =
        if (module == "app") File(appModuleDir, "src/main/res")
        else File(repoRoot, "$module/src/main/res")

    private fun entries(module: String, dirName: String = "values"): List<Entry> {
        val res = File(resourceRoot(module), dirName)
        if (!res.isDirectory) return emptyList()
        return res.listFiles { f -> f.extension == "xml" }.orEmpty().flatMap { file ->
            val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
            val out = mutableListOf<Entry>()
            for (kind in listOf("string", "plurals", "string-array")) {
                val nodes = doc.getElementsByTagName(kind)
                for (i in 0 until nodes.length) {
                    val el = nodes.item(i) as Element
                    val name = el.getAttribute("name").takeIf { it.isNotEmpty() } ?: continue
                    val value = when (kind) {
                        "string" -> el.textContent
                        else -> (0 until el.getElementsByTagName("item").length).joinToString("|") { j ->
                            val item = el.getElementsByTagName("item").item(j) as Element
                            item.getAttribute("quantity") + "=" + item.textContent
                        }
                    }
                    out += Entry(kind, name, value.trim())
                }
            }
            out
        }
    }

    private fun drifting(all: Map<String, List<Entry>>): List<String> {
        val byName = mutableMapOf<Pair<String, String>, MutableSet<String>>()
        for (entry in all.values.flatten()) {
            byName.getOrPut(entry.kind to entry.name) { mutableSetOf() }.add(entry.value)
        }
        return byName.filterValues { it.size > 1 }.keys.sortedBy { it.second }.map { (kind, name) ->
            val mods = all.filterValues { list -> list.any { it.kind == kind && it.name == name } }.keys
            "$kind/$name in $mods: ${byName[kind to name]}"
        }
    }

    @Test
    fun `duplicated resources keep identical values`() {
        val problems = drifting(modules.associateWith { entries(it) })
        assertTrue(
            "Duplicated resources have different English values:\n" + problems.joinToString("\n"),
            problems.isEmpty(),
        )
    }

    @Test
    fun `duplicated localized resources keep identical values`() {
        val localeDirs = modules.flatMap { module ->
            resourceRoot(module).listFiles { f -> f.isDirectory && f.name.startsWith("values-") }
                .orEmpty()
                .map { it.name }
        }.toSortedSet()

        val problems = localeDirs.flatMap { locale ->
            drifting(modules.associateWith { entries(it, locale) })
                .map { "$locale: $it" }
        }
        assertTrue(
            "Duplicated resources have different localized values:\n" + problems.joinToString("\n"),
            problems.isEmpty(),
        )
    }

    @Test
    fun `module resource dirs stay parseable`() {
        for (module in modules) {
            val list = entries(module)
            assertEquals("duplicate res keys in $module", list.map { it.kind to it.name }.distinct().size, list.size)
        }
    }
}
