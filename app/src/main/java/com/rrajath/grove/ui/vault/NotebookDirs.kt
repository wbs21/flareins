package com.rrajath.grove.ui.vault

/**
 * A vault-relative `.org` path, kept only for the folder-suggestion list used by
 * the refile/target pickers. The old Notebooks tree and pin/colour models were
 * removed with the Notebooks screen.
 */
data class NotebookItem(val fileName: String) {
    /** Parent directory of [fileName], or `""` for a root-level file. */
    val dir: String get() = fileName.substringBeforeLast('/', "")
}

private fun ancestorDirs(dir: String): List<String> {
    if (dir.isEmpty()) return emptyList()
    val segments = dir.split('/')
    return (1..segments.size).map { segments.subList(0, it).joinToString("/") }
}

/** Every directory that appears in [items], including intermediate ancestors. */
fun allFolderDirs(items: List<NotebookItem>): Set<String> =
    items.flatMapTo(mutableSetOf()) { ancestorDirs(it.dir) }
