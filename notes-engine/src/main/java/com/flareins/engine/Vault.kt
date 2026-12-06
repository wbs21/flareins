package com.flareins.engine

import java.io.File
import java.io.InputStream

data class VaultConfig(
    /** Relative path template for daily journal pages. `{date}` is `yyyy-MM-dd` in local time. */
    val journalPathTemplate: String = "journals/{date}.md",
    val pagesDirectory: String = "pages",
    val archiveDirectory: String = "Archive",
) {
    companion object {
        val DEFAULT = VaultConfig()
    }
}

/**
 * Markdown vault facade. Path rules live here; byte access is delegated so the
 * same engine can run on a normal directory or on a user-picked SAF tree.
 */
class Vault(
    val root: File,
    val config: VaultConfig = VaultConfig.DEFAULT,
    private val backend: VaultBackend = LocalVaultBackend(root, PathResolver(root)),
) {
    val resolver = PathResolver(root)

    /** True when [root] is a real directory the engine can open with File APIs. */
    val isLocal: Boolean get() = backend is LocalVaultBackend

    init {
        if (isLocal) root.mkdirs()
    }

    fun normalize(relative: String): String = PathResolver.normalizePath(relative)

    fun journalPath(forDate: java.util.Date = java.util.Date()): String =
        config.journalPathTemplate.replace("{date}", format(forDate, "yyyy-MM-dd"))

    fun archivePath(forDate: java.util.Date = java.util.Date()): String =
        "${config.archiveDirectory}/${format(forDate, "yyyy-MM")}.md"

    fun pagePath(named: String): String {
        val clean = if (named.endsWith(".md")) named else "$named.md"
        return if (clean.contains("/")) clean else "${config.pagesDirectory}/$clean"
    }

    fun exists(relative: String): Boolean = backend.exists(normalize(relative))

    fun read(relative: String): String = backend.read(normalize(relative))

    fun readBytes(relative: String): ByteArray = backend.readBytes(normalize(relative))

    fun signature(relative: String): FileSignature? = backend.signature(normalize(relative))

    /** All non-dot files (notes + attachments), relative to the vault root. */
    fun listFiles(): List<VaultFile> = backend.listFiles()

    fun listMarkdownFiles(): List<String> =
        listFiles()
            .asSequence()
            .map { it.path }
            .filter { it.endsWith(".md", ignoreCase = true) }
            .sorted()
            .toList()

    fun write(text: String, to: String) = backend.write(normalize(to), text)

    fun writeBytes(input: InputStream, to: String) = backend.writeBytes(normalize(to), input)

    fun remove(relative: String) = backend.remove(normalize(relative))

    fun export(to: File): ExportManifest = backend.export(to)

    private companion object {
        fun format(date: java.util.Date, pattern: String): String {
            val formatter = java.text.SimpleDateFormat(pattern, java.util.Locale.US)
            formatter.timeZone = java.util.TimeZone.getDefault()
            return formatter.format(date)
        }
    }
}
