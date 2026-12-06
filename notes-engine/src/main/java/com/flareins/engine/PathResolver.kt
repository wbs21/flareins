package com.flareins.engine

import java.io.File

/** Single security gate for path handling: normalization, vault containment and symlink rejection. */
class PathResolver(val root: File) {

    /** Normalizes a relative vault path and guarantees it stays inside the vault root. */
    fun normalize(relative: String): String = normalizePath(relative)

    companion object {
        /** Pure path normalization, usable by vaults backed by SAF where no File exists. */
        fun normalizePath(relative: String): String {
            require(relative.isNotEmpty()) { throw EngineError(EngineError.Code.INVALID_PATH, "empty path") }
            if (relative.startsWith("/")) throw EngineError(EngineError.Code.ABSOLUTE_PATH, relative)

            val parts = mutableListOf<String>()
            for (component in relative.split("/").filter { it.isNotEmpty() }) {
                when (component) {
                    "." -> continue
                    ".." -> {
                        if (parts.isEmpty()) throw EngineError(EngineError.Code.PATH_ESCAPES_VAULT, relative)
                        parts.removeAt(parts.lastIndex)
                    }
                    else -> parts.add(component)
                }
            }
            if (parts.isEmpty()) throw EngineError(EngineError.Code.INVALID_PATH, relative)
            return parts.joinToString("/")
        }
    }

    /** Resolves a relative path to an absolute File inside the vault. */
    fun resolve(relative: String): File {
        val normalized = normalize(relative)
        val canonicalRoot = try {
            root.canonicalFile
        } catch (error: Exception) {
            throw EngineError(
                EngineError.Code.IO_FAILED,
                "cannot resolve vault root: ${error.message ?: error.javaClass.simpleName}",
            )
        }
        val file = try {
            File(canonicalRoot, normalized).canonicalFile
        } catch (error: Exception) {
            throw EngineError(
                EngineError.Code.IO_FAILED,
                "$relative: ${error.message ?: error.javaClass.simpleName}",
            )
        }
        val rootPath = canonicalRoot.path.let { if (it.endsWith("/")) it else "$it/" }
        if (!file.path.startsWith(rootPath)) {
            throw EngineError(EngineError.Code.PATH_ESCAPES_VAULT, relative)
        }
        return file
    }

    /** Rejects symlinks anywhere along a relative path (both files and directories). */
    fun rejectSymlinks(relative: String) {
        val normalized = normalize(relative)
        var current = root.canonicalFile
        for (component in normalized.split("/")) {
            current = File(current, component)
            val absolute = current.absoluteFile
            if (current != absolute.canonicalFile) {
                throw EngineError(EngineError.Code.SYMLINK_REJECTED, normalized)
            }
        }
    }
}
