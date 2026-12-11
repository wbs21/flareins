package com.rrajath.grove.coreorg.vault

import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.ThreadContextElement
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/**
 * A change to the vault, published after the write that produced it committed.
 *
 * This is the single fan-out point the app uses to keep derived state honest:
 * the Room task index, the notes-engine index, reminder alarms, widget IPC and
 * search all listen to [VaultGate.changes] instead of being called ad hoc from
 * whichever component happened to write a file.
 */
sealed interface VaultChange {
    /** Vault-relative path, `/` separators. Empty for bulk [Synced]. */
    val path: String

    data class Created(override val path: String, val revision: String? = null) : VaultChange

    data class Updated(override val path: String, val revision: String? = null) : VaultChange

    data class Deleted(override val path: String) : VaultChange

    /** A sync pass landed changes; consumers should rescan their own scope. */
    data class Synced(
        val uploaded: Int,
        val downloaded: Int,
        val deleted: Int,
    ) : VaultChange {
        override val path: String = ""
    }
}

/**
 * The one write lock for the whole vault, shared by every writer:
 *
 * - FlareIns' org [com.rrajath.grove.coreorg.vault.Vault] (task editor, agenda,
 *   widget and notification actions),
 * - the notes engine's synchronous writes (editor saves, attachment moves),
 * - the notes engine's LAN sync ([com.flareins.app.lan.LanService]),
 * - backup restore and any other component that merges files.
 *
 * A single lock is deliberate: some writes span files (archiving, refiling),
 * and the task side and the Flare side address the same `.org` files under
 * `FlareIns/`. Per-file locks would let the two sides overwrite each other.
 *
 * The gate is **reentrant for the logical writer that holds it**, not for
 * arbitrary callers: coroutine writers take [withWriteLock]; synchronous
 * writers (the notes engine's file API) take [withWriteLockBlocking]. When the
 * synchronous call originates from a coroutine that already holds the gate,
 * the current thread carries the holder token installed by
 * [GateOwner], so the nested call runs without re-acquiring and cannot
 * deadlock. A sync call from any other thread waits normally.
 */
class VaultGate {
    private val mutex = Mutex()

    /** The raw mutex, for APIs that take one directly (e.g. [com.rrajath.grove.coreorg.vault.Vault]). */
    val writeMutex: Mutex get() = mutex

    @Volatile
    private var owner: Any? = null

    private val _changes = MutableSharedFlow<VaultChange>(
        replay = 0,
        extraBufferCapacity = 64,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )

    /** Every committed vault change, in publication order (best effort). */
    val changes: SharedFlow<VaultChange> = _changes.asSharedFlow()

    /** Takes the vault write lock for the duration of [block], re-entering when already held. */
    suspend fun <T> withWriteLock(block: suspend () -> T): T {
        if (isHeldByCurrentThread()) return block()
        return mutex.withLock {
            val token = Any()
            owner = token
            try {
                withContext(GateOwner(token)) { block() }
            } finally {
                owner = null
            }
        }
    }

    /**
     * The blocking counterpart used by synchronous writers (the notes engine).
     * Re-enters when the calling thread is executing inside [withWriteLock]
     * (or a previous [withWriteLockBlocking]) so nested writes cannot deadlock.
     */
    fun <T> withWriteLockBlocking(block: () -> T): T {
        if (isHeldByCurrentThread()) return block()
        return runBlocking {
            mutex.withLock {
                val token = Any()
                owner = token
                try {
                    withContext(GateOwner(token)) { block() }
                } finally {
                    owner = null
                }
            }
        }
    }

    val isHeld: Boolean get() = owner != null

    fun publish(change: VaultChange) {
        _changes.tryEmit(change)
    }

    private fun isHeldByCurrentThread(): Boolean {
        val token = threadToken.get() ?: return false
        return token === owner
    }

    /**
     * Installs the holder token in a thread-local around every resumption of
     * the owning coroutine, so synchronous calls made anywhere inside the
     * block (even after a dispatcher switch) see that the gate is held.
     */
    private class GateOwner(private val token: Any) :
        ThreadContextElement<Any?>,
        AbstractCoroutineContextElement(Key) {
        companion object Key : CoroutineContext.Key<GateOwner>

        override fun updateThreadContext(context: CoroutineContext): Any? =
            threadToken.get().also { threadToken.set(token) }

        override fun restoreThreadContext(context: CoroutineContext, oldState: Any?) {
            threadToken.set(oldState)
        }
    }

    companion object {
        private val threadToken = ThreadLocal<Any?>()
    }
}
