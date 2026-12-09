package com.rrajath.grove.vault

/**
 * Compatibility aliases for the plain-JVM file store and its ignore parser.
 * They now live in :core-org so feature modules' JVM tests can use the real
 * filesystem implementation without depending on :app.
 */
typealias JvmFileStore = com.rrajath.grove.coreorg.vault.JvmFileStore
typealias IgnorePatterns = com.rrajath.grove.coreorg.vault.IgnorePatterns
