package com.rrajath.grove.coreorg.attach

/** Joins path parts with `/`, ignoring empty parts. Not normalized. */
fun joinPath(vararg parts: String): String =
    parts.filter { it.isNotEmpty() }.joinToString("/")

/**
 * Normalizes a vault-relative path: drops empty and `.` segments, collapses
 * `..`. A leading `/` means the vault root. Null when the path climbs above the
 * root. The empty string is the vault root itself.
 */
fun normalizeVaultPath(path: String): String? {
    val out = ArrayDeque<String>()
    for (seg in path.split('/')) {
        when (seg) {
            "", "." -> Unit
            ".." -> if (out.isEmpty()) return null else out.removeLast()
            else -> out.addLast(seg)
        }
    }
    return out.joinToString("/")
}
