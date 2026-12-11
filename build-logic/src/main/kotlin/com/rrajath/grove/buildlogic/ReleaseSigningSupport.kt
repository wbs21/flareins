package com.rrajath.grove.buildlogic

import java.io.File
import java.security.KeyStore
import org.gradle.api.Project

/** Validated release signing material read from CI environment variables. */
data class ReleaseSigning(
    val storeFile: File,
    val storePassword: String,
    val keyAlias: String,
    val keyPassword: String,
)

/**
 * Resolves release signing from the environment. A missing or broken secret
 * degrades to an unsigned release build instead of failing packaging, matching
 * local `assembleRelease` behaviour.
 */
fun Project.resolveReleaseSigning(): ReleaseSigning? {
    val path = System.getenv("SIGNING_KEYSTORE_PATH")?.takeIf { it.isNotBlank() } ?: return null
    val storePassword = System.getenv("SIGNING_STORE_PASSWORD").orEmpty()
    val keyAlias = System.getenv("SIGNING_KEY_ALIAS").orEmpty()
    val keyPassword = System.getenv("SIGNING_KEY_PASSWORD").orEmpty()
    val store = file(path)

    fun disable(reason: String): ReleaseSigning? {
        logger.warn("Release signing disabled: $reason. Building an unsigned release APK.")
        return null
    }

    if (!store.exists()) return disable("keystore '$path' not found")
    if (keyAlias.isBlank()) return disable("SIGNING_KEY_ALIAS is empty")
    val keystore = listOf("PKCS12", "JKS").firstNotNullOfOrNull { type ->
        runCatching {
            KeyStore.getInstance(type).apply {
                store.inputStream().use { load(it, storePassword.toCharArray()) }
            }
        }.getOrNull()
    } ?: return disable("could not open keystore (wrong store password or unknown format)")
    if (!keystore.containsAlias(keyAlias)) return disable("alias '$keyAlias' not found in keystore")
    val keyUsable = runCatching {
        keystore.getKey(keyAlias, keyPassword.toCharArray()) != null
    }.getOrDefault(false)
    if (!keyUsable) return disable("wrong key password for alias '$keyAlias'")
    return ReleaseSigning(store, storePassword, keyAlias, keyPassword)
}
