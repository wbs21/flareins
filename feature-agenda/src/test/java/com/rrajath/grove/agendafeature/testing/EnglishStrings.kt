package com.rrajath.grove.agendafeature.testing

import com.rrajath.grove.agendafeature.R
import com.rrajath.grove.coremodel.ui.util.UiText
import org.w3c.dom.Element
import java.io.File
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Resolves a [UiText] to its English text on the plain JVM (no Robolectric), by
 * reading the module's base `res/values/strings*.xml`. Mirrors `:app`'s helper so
 * the pure bucket tests keep asserting readable text like "Today".
 * Plurals pick `one` for 1 and `other` for everything else (English rules).
 */
fun UiText.english(): String = when (this) {
    is UiText.Raw -> value
    is UiText.Res -> EnglishStrings.format(EnglishStrings.string(id), args)
    is UiText.Plural -> EnglishStrings.format(EnglishStrings.plural(id, count), args)
}

private object EnglishStrings {
    private val strings = mutableMapOf<String, String>()
    private val plurals = mutableMapOf<String, Map<String, String>>()

    init {
        resourceDir().listFiles { f -> f.name.startsWith("strings") && f.extension == "xml" }.orEmpty().forEach { file ->
            val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
            val strs = doc.getElementsByTagName("string")
            for (i in 0 until strs.length) {
                val e = strs.item(i) as Element
                strings[e.getAttribute("name")] = unescape(e.textContent)
            }
            val pls = doc.getElementsByTagName("plurals")
            for (i in 0 until pls.length) {
                val e = pls.item(i) as Element
                val items = e.getElementsByTagName("item")
                plurals[e.getAttribute("name")] = (0 until items.length).associate { j ->
                    val item = items.item(j) as Element
                    item.getAttribute("quantity") to unescape(item.textContent)
                }
            }
        }
    }

    /** Base English resource dir, whether Gradle runs from the repo root or the module. */
    private fun resourceDir(): File =
        File("feature-agenda/src/main/res/values").takeIf { it.isDirectory }
            ?: File("src/main/res/values")

    private fun nameOf(id: Int): String =
        R.string::class.java.fields.firstOrNull { it.getInt(null) == id }?.name
            ?: error("no R.string for $id")

    fun string(id: Int): String {
        val name = nameOf(id)
        return strings[name] ?: error("no English string $name")
    }

    fun plural(id: Int, count: Int): String {
        val name = R.plurals::class.java.fields.firstOrNull { it.getInt(null) == id }?.name
            ?: error("no R.plurals for $id")
        val forms = plurals[name] ?: error("no English plurals $name")
        return forms[if (count == 1) "one" else "other"] ?: forms.getValue("other")
    }

    fun format(pattern: String, args: List<Any>): String {
        if (args.isEmpty()) return pattern
        val resolved = args.map { if (it is UiText) it.english() else it }.toTypedArray()
        return String.format(Locale.US, pattern, *resolved)
    }

    private fun unescape(s: String): String = s.replace("\\'", "'").replace("\\\"", "\"").replace("\\n", "\n")
}
