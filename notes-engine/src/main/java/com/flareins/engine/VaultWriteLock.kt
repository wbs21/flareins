package com.flareins.engine

/**
 * The process-wide vault write lock as the synchronous engine sees it.
 *
 * The engine's file API is blocking, so it takes [withLockBlocking]; the app
 * backs this with the same gate the coroutine writers use, which makes the
 * engine's writes serialize with the task vault, LAN sync and backup restore.
 * Implementations must be reentrant for the writer that already holds them
 * (see the app's `VaultGate` adapter).
 */
interface VaultWriteLock {
    /** Coroutine entry point, for callers that live in suspend code. */
    suspend fun <T> withLock(block: suspend () -> T): T

    /** Blocking entry point, used by [Engine]'s synchronous write methods. */
    fun <T> withLockBlocking(block: () -> T): T

    companion object {
        /** Used by tests and standalone engines: no cross-component serialization. */
        val NONE: VaultWriteLock = object : VaultWriteLock {
            override suspend fun <T> withLock(block: suspend () -> T): T = block()
            override fun <T> withLockBlocking(block: () -> T): T = block()
        }
    }
}
