package com.rrajath.grove.widgetfeature.widget

import com.rrajath.grove.coremodel.settings.GroveSettings

/**
 * Where the widget quick-add composer saves a task: a file plus an optional
 * heading path inside it (empty = bottom of the file). Set in Settings § Widget;
 * until then it uses the single task file, `tasks.org`.
 */
data class QuickAddTarget(val fileName: String, val headingPath: List<String>) {

    /** "tasks › Work › Inbox": shown in the composer and on the Settings § Widget row. */
    val label: String get() = (listOf(fileName.removeSuffix(".org")) + headingPath).joinToString(" › ")

    companion object {
        fun from(settings: GroveSettings): QuickAddTarget {
            val file = settings.quickAddTargetFile ?: GroveSettings.DEFAULT_TODO_FILE
            return QuickAddTarget(file, splitPath(settings.quickAddHeadingPath))
        }

        private fun splitPath(path: String): List<String> = path.split('/').filter { it.isNotEmpty() }
    }
}
