package com.rrajath.grove.vault

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * One-time, non-destructive merge when the user switches vault roots. Existing
 * files at the destination always win; only missing files are copied.
 */
object VaultMigration {

    suspend fun privateToSaf(
        context: Context,
        roots: SafVaultRoots,
        tasksRoot: File,
        notesRoot: File,
        checkinsRoot: File,
        accountRoot: File,
    ): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            copyPrivateInto(
                SafFileStore(
                    context,
                    roots.root,
                    skipAttachShards = false,
                    rootDocIdOverride = roots.tasksDocId,
                ),
                tasksRoot,
            )
            copyPrivateInto(
                SafFileStore(
                    context,
                    roots.root,
                    skipAttachShards = false,
                    rootDocIdOverride = roots.notesDocId,
                ),
                notesRoot,
            )
            roots.checkinsDocId?.takeIf { it.isNotBlank() }?.let { checkinsDocId ->
                copyPrivateInto(
                    SafFileStore(
                        context,
                        roots.root,
                        skipAttachShards = false,
                        rootDocIdOverride = checkinsDocId,
                    ),
                    checkinsRoot,
                )
            }
            roots.accountDocId?.takeIf { it.isNotBlank() }?.let { accountDocId ->
                copyPrivateInto(
                    SafFileStore(
                        context,
                        roots.root,
                        skipAttachShards = false,
                        rootDocIdOverride = accountDocId,
                    ),
                    accountRoot,
                )
            }
            true
        }.getOrDefault(false)
    }

    suspend fun safToPrivate(
        context: Context,
        roots: SafVaultRoots,
        tasksRoot: File,
        notesRoot: File,
        checkinsRoot: File,
        accountRoot: File,
    ): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            copySafInto(
                SafFileStore(
                    context,
                    roots.root,
                    skipAttachShards = false,
                    rootDocIdOverride = roots.tasksDocId,
                ),
                tasksRoot,
            )
            copySafInto(
                SafFileStore(
                    context,
                    roots.root,
                    skipAttachShards = false,
                    rootDocIdOverride = roots.notesDocId,
                ),
                notesRoot,
            )
            roots.checkinsDocId?.takeIf { it.isNotBlank() }?.let { checkinsDocId ->
                copySafInto(
                    SafFileStore(
                        context,
                        roots.root,
                        skipAttachShards = false,
                        rootDocIdOverride = checkinsDocId,
                    ),
                    checkinsRoot,
                )
            }
            roots.accountDocId?.takeIf { it.isNotBlank() }?.let { accountDocId ->
                copySafInto(
                    SafFileStore(
                        context,
                        roots.root,
                        skipAttachShards = false,
                        rootDocIdOverride = accountDocId,
                    ),
                    accountRoot,
                )
            }
            true
        }.getOrDefault(false)
    }

    /** Non-destructively copies missing private files into an already-scoped store. */
    internal suspend fun copyPrivateInto(store: SafFileStore, sourceRoot: File) {
        if (!sourceRoot.isDirectory) return
        sourceRoot.walkTopDown()
            .onEnter { it == sourceRoot || !it.name.startsWith(".") }
            .filter { it.isFile && !it.name.startsWith(".") }
            .forEach { source ->
                val relative = source.toRelativeString(sourceRoot).replace(File.separatorChar, '/')
                if (store.exists(relative)) return@forEach
                store.createBinary(relative)
                store.openOutput(relative).use { output -> source.inputStream().use { it.copyTo(output) } }
            }
        store.dropRawSnapshots()
    }

    private suspend fun copySafInto(store: SafFileStore, targetRoot: File) {
        store.list().forEach { entry ->
            val target = File(targetRoot, entry.name)
            target.parentFile?.mkdirs()
            store.openInput(entry.name).use { input ->
                target.outputStream().use { output -> input.copyTo(output) }
            }
        }
    }
}
