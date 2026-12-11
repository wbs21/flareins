package com.rrajath.grove.di

import com.flareins.engine.VaultWriteLock
import com.rrajath.grove.R
import com.rrajath.grove.coreorg.attach.AttachSkipRoots
import com.rrajath.grove.coreorg.org.OrgKeywords
import com.rrajath.grove.coreorg.vault.FileStore
import com.rrajath.grove.coreorg.vault.SharedWriteGateFileStore
import com.rrajath.grove.coreorg.vault.Vault
import com.rrajath.grove.coreorg.vault.VaultGate
import com.rrajath.grove.vault.FlareVaultLayout
import com.rrajath.grove.vault.IgnorePatterns
import com.rrajath.grove.vault.JvmFileStore
import com.rrajath.grove.vault.LineEndingFileStore
import com.rrajath.grove.vault.SafFileStore
import com.rrajath.grove.vault.SafVault
import com.rrajath.grove.vault.TestVaultHook
import com.rrajath.grove.vault.VaultLocation
import com.rrajath.grove.vault.VaultMigration
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.withContext

/**
 * Vault-side process singletons: where the vault lives, the one write gate, and
 * the task / check-in / account [FileStore]s plus the parsed [Vault] façade.
 *
 * The stores are assembled from the user's settings, the attach config and the
 * optional SAF tree, so this graph intentionally depends on the attachment and
 * settings graphs through [AppGraph]; those references stay lazy, which keeps
 * the `fileStore <-> attachConfigSource` pair from recursing during creation.
 */
internal class VaultGraph(private val root: AppGraph) {

    private val app get() = root.app

    /**
     * The whole Obsidian mirror. Flare-owned data lives under [flareRoot], while
     * the rest of the tree belongs to the user's Obsidian vault.
     */
    val vaultRoot: File by lazy { File(app.filesDir, "flareins/vault").apply { mkdirs() } }

    private val vaultLayout: FlareVaultLayout by lazy {
        FlareVaultLayout(vaultRoot, app.getString(R.string.app_name))
            .also { it.createFlareDirs() }
    }

    val flareRoot: File get() = vaultLayout.flareRoot
    val tasksRoot: File get() = vaultLayout.tasksRoot
    val notesRoot: File get() = vaultLayout.notesRoot
    val checkinsRoot: File get() = vaultLayout.checkinsRoot
    val accountRoot: File get() = vaultLayout.accountRoot

    /** Vault-relative directory for notes created by FlareIns, e.g. `FlareIns/notes`. */
    val notesDirRelative: String
        get() = "${vaultLayout.flareDirName}/${FlareVaultLayout.NOTES_DIR}"

    /** Name of the Flare-owned root inside the vault (`FlareIns`). */
    internal val flareDirName: String get() = vaultLayout.flareDirName

    /** The user-picked SAF vault, or null for the app-private default. */
    val vaultLocation: VaultLocation.Stored by lazy { VaultLocation.load(app) }

    /**
     * The single write lock shared by FlareIns' task [Vault] and the Flare LAN
     * sync. Both sides address the same `.org` files under `FlareIns/`, so a
     * second, independent lock would let them race.
     */
    val vaultGate: VaultGate = VaultGate()

    /**
     * [vaultGate] in the shape the notes engine and sync stack take: a
     * blocking entry point for the engine's synchronous writes and a suspending
     * one for LAN sync and recovery. Same underlying lock, so an editor save
     * can never interleave with a sync pass.
     */
    internal val vaultWriteLock: VaultWriteLock by lazy {
        object : VaultWriteLock {
            override suspend fun <T> withLock(block: suspend () -> T): T =
                vaultGate.withWriteLock(block)

            override fun <T> withLockBlocking(block: () -> T): T =
                vaultGate.withWriteLockBlocking(block)
        }
    }

    /**
     * The task file store. With a user-picked SAF vault it reads/writes only
     * that vault's `tasks/` subtree; otherwise the task library lives under the
     * app-private `tasks/` directory. [TestVaultHook.root] still overrides both
     * for Maestro / macrobenchmark.
     */
    val fileStore: StateFlow<FileStore?> by lazy {
        combine(
            root.settingsRepository.settings.map { it.ignoreList }.distinctUntilChanged(),
            TestVaultHook.root,
            // Like the ignore list, a new config builds a new store: fresh listing caches, and
            // SyncManager.attach requests the sync that reindexes under the new shard skip.
            // Null until settings load, so a store never exists under a stand-in config.
            root.attachConfigSource.config,
        ) { ignoreListText, testRoot, attachConfig ->
            val ignore = IgnorePatterns(ignoreListText)
            val attachRoots = attachConfig?.let { AttachSkipRoots.of(it.idDir, it.isVaultRoot) }
            val location = vaultLocation
            val safRoot = location.root
            val safTasksDoc = location.tasksDocId
            when {
                attachRoots == null -> null
                testRoot != null -> JvmFileStore(testRoot, ignore, attachRoots = attachRoots)
                safRoot != null && safTasksDoc != null -> SafFileStore(
                    context = app,
                    treeUri = safRoot,
                    ignore = ignore,
                    attachRoots = attachRoots,
                    rootDocIdOverride = safTasksDoc,
                )
                else -> JvmFileStore(tasksRoot, ignore, attachRoots = attachRoots)
            }?.let { store -> SharedWriteGateFileStore(LineEndingFileStore(store), vaultGate.writeMutex) }
        }.stateIn(root.appScope, SharingStarted.Eagerly, null)
    }

    /** Cached after a legacy SAF vault gets its lazily-created `checkins/` child. */
    @Volatile
    private var safCheckinsDocId: String? = null

    /**
     * The check-in library: one Org file per project under `checkins/`. Local
     * only, like tasks; not part of the notes LAN sync. Follows the task/notes
     * vault: a SAF vault gets its own `checkins/` subtree, otherwise the
     * app-private vault is used.
     */
    val checkinsStore: StateFlow<FileStore?> by lazy {
        combine(
            root.settingsRepository.settings.map { it.ignoreList }.distinctUntilChanged(),
            TestVaultHook.root,
            root.attachConfigSource.config,
        ) { ignoreListText, testRoot, attachConfig ->
            val ignore = IgnorePatterns(ignoreListText)
            val attachRoots = attachConfig?.let { AttachSkipRoots.of(it.idDir, it.isVaultRoot) }
            val location = vaultLocation
            val safRoot = location.root
            when {
                attachRoots == null -> null
                testRoot != null -> JvmFileStore(
                    File(testRoot, "checkins"),
                    ignore,
                    attachRoots = attachRoots,
                )
                safRoot != null -> {
                    val docId = safCheckinsDocId
                        ?: location.checkinsDocId?.takeIf { it.isNotBlank() }
                        ?: location.flareDocId?.takeIf { it.isNotBlank() }?.let { flareDocId ->
                            withContext(Dispatchers.IO) {
                                SafVault.ensureChild(app, safRoot, flareDocId, "checkins")
                                    ?.also { created ->
                                        // A SAF vault saved before check-ins moved into
                                        // the tree still has its projects in app storage.
                                        val copied = if (location.checkinsDocId.isNullOrBlank()) {
                                            runCatching {
                                                VaultMigration.copyPrivateInto(
                                                    SafFileStore(
                                                        context = app,
                                                        treeUri = safRoot,
                                                        ignore = ignore,
                                                        attachRoots = attachRoots,
                                                        rootDocIdOverride = created,
                                                    ),
                                                    checkinsRoot,
                                                )
                                            }.isSuccess
                                        } else {
                                            true
                                        }
                                        // Persist only after a successful migration; a
                                        // retry on the next launch can still copy.
                                        if (copied) {
                                            VaultLocation.saveCheckinsDocId(app, created)
                                        }
                                    }
                            }
                        }
                    if (docId == null) {
                        // The SAF tree is unreadable; keep check-ins usable locally.
                        JvmFileStore(checkinsRoot, ignore, attachRoots = attachRoots)
                    } else {
                        safCheckinsDocId = docId
                        SafFileStore(
                            context = app,
                            treeUri = safRoot,
                            ignore = ignore,
                            attachRoots = attachRoots,
                            rootDocIdOverride = docId,
                        )
                    }
                }
                else -> JvmFileStore(checkinsRoot, ignore, attachRoots = attachRoots)
            }?.let { store -> SharedWriteGateFileStore(LineEndingFileStore(store), vaultGate.writeMutex) }
        }.stateIn(root.appScope, SharingStarted.Eagerly, null)
    }

    /** Cached after a legacy SAF vault gets its lazily-created `account/` child. */
    @Volatile
    private var safAccountDocId: String? = null

    /**
     * The accounting library: one `account.org` under `account/`. Local only,
     * like check-ins; it follows the task/notes vault and never joins LAN sync.
     */
    val accountStore: StateFlow<FileStore?> by lazy {
        combine(
            root.settingsRepository.settings.map { it.ignoreList }.distinctUntilChanged(),
            TestVaultHook.root,
            root.attachConfigSource.config,
        ) { ignoreListText, testRoot, attachConfig ->
            val ignore = IgnorePatterns(ignoreListText)
            val attachRoots = attachConfig?.let { AttachSkipRoots.of(it.idDir, it.isVaultRoot) }
            val location = vaultLocation
            val safRoot = location.root
            when {
                attachRoots == null -> null
                testRoot != null -> JvmFileStore(
                    File(testRoot, "account"),
                    ignore,
                    attachRoots = attachRoots,
                )
                safRoot != null -> {
                    val docId = safAccountDocId
                        ?: location.accountDocId?.takeIf { it.isNotBlank() }
                        ?: location.flareDocId?.takeIf { it.isNotBlank() }?.let { flareDocId ->
                            withContext(Dispatchers.IO) {
                                SafVault.ensureChild(app, safRoot, flareDocId, "account")
                                    ?.also { created ->
                                        // A SAF vault saved before accounting moved into
                                        // the tree still has its book in app storage.
                                        val copied = if (location.accountDocId.isNullOrBlank()) {
                                            runCatching {
                                                VaultMigration.copyPrivateInto(
                                                    SafFileStore(
                                                        context = app,
                                                        treeUri = safRoot,
                                                        ignore = ignore,
                                                        attachRoots = attachRoots,
                                                        rootDocIdOverride = created,
                                                    ),
                                                    accountRoot,
                                                )
                                            }.isSuccess
                                        } else {
                                            true
                                        }
                                        if (copied) {
                                            VaultLocation.saveAccountDocId(app, created)
                                        }
                                    }
                            }
                        }
                    if (docId == null) {
                        JvmFileStore(accountRoot, ignore, attachRoots = attachRoots)
                    } else {
                        safAccountDocId = docId
                        SafFileStore(
                            context = app,
                            treeUri = safRoot,
                            ignore = ignore,
                            attachRoots = attachRoots,
                            rootDocIdOverride = docId,
                        )
                    }
                }
                else -> JvmFileStore(accountRoot, ignore, attachRoots = attachRoots)
            }?.let { store -> SharedWriteGateFileStore(LineEndingFileStore(store), vaultGate.writeMutex) }
        }.stateIn(root.appScope, SharingStarted.Eagerly, null)
    }

    val vault: StateFlow<Vault?> by lazy {
        combine(fileStore, root.keywords) { store, kw ->
            store?.let { Vault(it, kw, writeMutex = vaultGate.writeMutex, onChange = vaultGate::publish) }
        }
            .stateIn(root.appScope, SharingStarted.Eagerly, null)
    }
}
