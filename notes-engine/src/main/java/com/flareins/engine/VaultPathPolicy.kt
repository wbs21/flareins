package com.flareins.engine

import java.util.Locale

/**
 * Canonical file scope for full-vault sync, search and backup. The desktop
 * plugin mirrors these rules in `plugin/src/vaultPolicy.ts`; change both
 * together so Android and Obsidian agree on what exists.
 *
 * Paths are vault-relative and always use `/` as the separator.
 */
object VaultPathPolicy {
    private val excludedDirectories = setOf(
        ".obsidian",
        ".trash",
        ".git",
        ".flareins",
        "node_modules",
        ".stfolder",
    )
    private val excludedFiles = setOf(
        ".ds_store",
        "thumbs.db",
        "desktop.ini",
    )
    private val excludedSuffixes = listOf(
        ".tmp",
        ".part",
        ".crdownload",
        ".swp",
    )

    /** True when any segment is a technical directory or the leaf is a temp/OS file. */
    fun isExcluded(relativePath: String): Boolean {
        val segments = relativePath.split('/').filter { it.isNotEmpty() }
        if (segments.isEmpty()) return true
        val directories = segments.dropLast(1)
        if (directories.any { it.lowercase(Locale.ROOT) in excludedDirectories }) return true
        val leaf = segments.last().lowercase(Locale.ROOT)
        if (leaf in excludedDirectories || leaf in excludedFiles) return true
        return excludedSuffixes.any { leaf.endsWith(it) } || leaf.endsWith("~")
    }

    /** Relative vault path accepted by sync and file APIs. */
    fun isSafeRelativePath(relativePath: String): Boolean {
        if (relativePath.isBlank()) return false
        if (relativePath.startsWith("/")) return false
        if (relativePath.contains('\\')) return false
        if (relativePath.contains('\u0000')) return false
        return relativePath.split('/').all { it.isNotEmpty() && it != "." && it != ".." }
    }

    /** A path both sides may list, read, write or delete. */
    fun isSyncable(relativePath: String): Boolean =
        isSafeRelativePath(relativePath) && !isExcluded(relativePath)

    /** Markdown notes are indexed and edited by the notes engine. */
    fun isMarkdown(relativePath: String): Boolean =
        relativePath.endsWith(".md", ignoreCase = true)

    /** UTF-8 file formats. Notes, Org records and JSON transfer as text, never base64. */
    fun isText(relativePath: String): Boolean =
        isMarkdown(relativePath) ||
            relativePath.endsWith(".org", ignoreCase = true) ||
            relativePath.endsWith(".json", ignoreCase = true)
}
