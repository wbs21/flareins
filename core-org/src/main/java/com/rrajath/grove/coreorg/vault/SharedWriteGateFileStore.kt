package com.rrajath.grove.coreorg.vault

import kotlinx.coroutines.sync.Mutex

/**
 * Decorator that advertises the vault-wide [Mutex] to feature repositories
 * without taking the lock itself.
 *
 * Backup restore already wraps whole archive writes in the same gate; if this
 * decorator also locked each operation, those paths would deadlock on a
 * non-reentrant [Mutex]. Instead, writer repositories read [writeMutex] and use
 * it as their own critical section, so every independent writer serializes on
 * one lock while callers that already hold it are left alone.
 */
class SharedWriteGateFileStore(
    private val delegate: FileStore,
    override val writeMutex: Mutex,
) : FileStore by delegate
