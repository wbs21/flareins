package com.rrajath.grove.accountfeature.testing

import com.rrajath.grove.coreorg.vault.FileEntry
import com.rrajath.grove.coreorg.vault.FileStore
import java.io.FileNotFoundException

/** Small in-memory [FileStore] for the module's pure JVM repository tests. */
class TestFileStore(initial: Map<String, String> = emptyMap()) : FileStore {

    private val files = initial.toMutableMap()

    override suspend fun list(): List<FileEntry> = files.entries
        .map { (name, content) -> FileEntry(name, 0L, content.length.toLong()) }
        .sortedBy { it.name }

    override suspend fun read(name: String): String =
        files[name] ?: throw FileNotFoundException(name)

    override suspend fun write(name: String, content: String) {
        files[name] = content
    }

    override suspend fun create(name: String): Boolean {
        if (files.containsKey(name)) return false
        files[name] = ""
        return true
    }

    override suspend fun rename(oldName: String, newName: String): Boolean {
        val content = files[oldName] ?: return false
        if (files.containsKey(newName)) return false
        files.remove(oldName)
        files[newName] = content
        return true
    }

    override suspend fun delete(name: String): Boolean = files.remove(name) != null

    override suspend fun exists(name: String): Boolean = files.containsKey(name)

    fun contains(name: String): Boolean = files.containsKey(name)
}
