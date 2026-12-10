package com.flareins.engine

import java.io.File

/**
 * Symlink detection that works on API 23, where `java.nio.file.Files`
 * (API 26+) is unavailable.
 *
 * Resolves every component below [root]'s canonical form and compares it with
 * its canonical path, the same way [PathResolver.rejectSymlinks] does. Starting
 * from the canonical root keeps symlinked ancestors (such as macOS `/var`)
 * from being reported as links themselves.
 */
object Symlinks {
    fun isSymbolicLink(root: File, file: File): Boolean {
        if (file == root) return false
        val canonicalRoot = try {
            root.canonicalFile
        } catch (_: Exception) {
            return true
        }
        var current = canonicalRoot
        for (part in file.relativeTo(root).path.split(File.separatorChar)) {
            if (part.isEmpty()) continue
            current = File(current, part)
            val canonical = try {
                current.canonicalFile
            } catch (_: Exception) {
                return true
            }
            if (current != canonical) return true
        }
        return false
    }
}
