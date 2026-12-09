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
 * extraction settles. A duplicated string/plural must keep identical English
 * values; otherwise one module drifts from the other and the same UI reads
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

    private fun entries(module: String): List<Entry> {
        val res = if (module == "app") File(appModuleDir, "src/main/res/values")
        else File(repoRoot, "$module/src/main/res/values")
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

    @Test
    fun `duplicated resources keep identical values`() {
        val all = modules.associateWith { entries(it) }
        // Key = (kind, name): find names that appear with more than one value.
        val byName = mutableMapOf<Pair<String, String>, MutableSet<String>>()
        for (entry in all.values.flatten()) {
            byName.getOrPut(entry.kind to entry.name) { mutableSetOf() }.add(entry.value)
        }
        val drifting = byName.filterValues { it.size > 1 }.keys.sortedBy { it.second }
        assertTrue(
            "Duplicated resources have different English values:\n" +
                drifting.joinToString("\n") { (kind, name) ->
                    val mods = all.filterValues { list -> list.any { it.kind == kind && it.name == name } }.keys
                    "$kind/$name in $mods: ${byName[kind to name]}"
                },
            drifting.isEmpty(),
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
