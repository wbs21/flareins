package com.rrajath.grove.testing.support

import com.rrajath.grove.R
import com.rrajath.grove.accountfeature.R as AccountFeatureR
import com.rrajath.grove.agendafeature.R as FeatureAgendaR
import com.rrajath.grove.attachlib.R as AttachR
import com.rrajath.grove.capturefeature.R as CaptureFeatureR
import com.rrajath.grove.checkinfeature.R as CheckinFeatureR
import com.rrajath.grove.coremodel.R as CoreModelR
import com.rrajath.grove.coreui.R as CoreUiR
import com.rrajath.grove.notesfeature.R as NotesFeatureR
import com.rrajath.grove.orgeditorui.R as OrgEditorUiR
import com.rrajath.grove.taskeditor.R as TaskEditorR
import com.rrajath.grove.widgetfeature.R as WidgetFeatureR
import com.rrajath.grove.coremodel.ui.util.UiText
import org.w3c.dom.Element
import java.io.File
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Resolves a [UiText] to its English text on the plain JVM (no Robolectric), by
 * reading the base `res/values/strings*.xml`. Lets pure-function tests keep
 * asserting readable text like "Today" after the code under test moved to [UiText].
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
        resourceDirs().forEach { dir ->
            dir.listFiles { f -> f.name.startsWith("strings") && f.extension == "xml" }.orEmpty().forEach { file ->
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
    }

    /** Base English resource dirs from every module that owns UI strings. */
    private fun resourceDirs(): List<File> = listOfNotNull(
        File(appModuleDir, "src/main/res/values").takeIf { it.isDirectory },
        modulePath("attach/src/main/res/values"),
        modulePath("core-model/src/main/res/values"),
        modulePath("core-ui/src/main/res/values"),
        modulePath("org-editor-ui/src/main/res/values"),
        modulePath("task-editor/src/main/res/values"),
        modulePath("feature-capture/src/main/res/values"),
        modulePath("feature-notes/src/main/res/values"),
        modulePath("feature-agenda/src/main/res/values"),
        modulePath("feature-widget/src/main/res/values"),
        modulePath("feature-checkin/src/main/res/values"),
        modulePath("feature-account/src/main/res/values"),
    )

    private fun modulePath(path: String): File? =
        File(path).takeIf { it.isDirectory }
            ?: File(appModuleDir.canonicalFile.parentFile, path).takeIf { it.isDirectory }

    private fun nameOf(id: Int, holders: List<Class<*>>): String =
        holders.firstNotNullOf { holder -> holder.fields.firstOrNull { it.getInt(null) == id }?.name }

    fun string(id: Int): String {
        val name = nameOf(id, STRING_HOLDERS)
        return strings[name] ?: error("no English string $name")
    }

    fun plural(id: Int, count: Int): String {
        val name = nameOf(id, PLURAL_HOLDERS)
        val forms = plurals[name] ?: error("no English plurals $name")
        return forms[if (count == 1) "one" else "other"] ?: forms.getValue("other")
    }

    fun format(pattern: String, args: List<Any>): String {
        if (args.isEmpty()) return pattern
        val resolved = args.map { if (it is UiText) it.english() else it }.toTypedArray()
        return String.format(Locale.US, pattern, *resolved)
    }

    private fun unescape(s: String): String = s.replace("\\'", "'").replace("\\\"", "\"").replace("\\n", "\n")

    private val STRING_HOLDERS = listOf(
        R.string::class.java, AttachR.string::class.java,
        CoreModelR.string::class.java, CoreUiR.string::class.java,
        OrgEditorUiR.string::class.java, TaskEditorR.string::class.java,
        CaptureFeatureR.string::class.java, NotesFeatureR.string::class.java,
        FeatureAgendaR.string::class.java, WidgetFeatureR.string::class.java, CheckinFeatureR.string::class.java,
        AccountFeatureR.string::class.java,
    )
    private val PLURAL_HOLDERS = listOf(
        R.plurals::class.java, AttachR.plurals::class.java,
        OrgEditorUiR.plurals::class.java, TaskEditorR.plurals::class.java,
        CaptureFeatureR.plurals::class.java, NotesFeatureR.plurals::class.java,
        FeatureAgendaR.plurals::class.java, WidgetFeatureR.plurals::class.java,
    )
}
