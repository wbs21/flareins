package com.flareins.engine

/** A least-privilege capability for one Engine consumer (App, future widget/AI...). */
class Scope(
    val label: String,
    read: List<String>,
    write: List<String>,
) {
    val readPrefixes: List<String> = normalize(read)
    val writePrefixes: List<String> = normalize(write)

    companion object {
        /** Full access to the entire vault. Used by the main App only. */
        val FULL = Scope("full", listOf(""), listOf(""))

        /** Read-only access to the whole vault. */
        val READ_ALL = Scope("readAll", listOf(""), emptyList())

        private fun normalize(prefixes: List<String>): List<String> =
            prefixes.map { it.trim('/') }.filter { !it.contains("..") }

        private fun matches(path: String, prefixes: List<String>): Boolean = prefixes.any { prefix ->
            if (prefix.isEmpty()) true else path == prefix || path.startsWith("$prefix/")
        }
    }

    fun canRead(path: String): Boolean = matches(path, readPrefixes)
    fun canWrite(path: String): Boolean = matches(path, writePrefixes)

    override fun equals(other: Any?): Boolean =
        other is Scope && label == other.label &&
            readPrefixes == other.readPrefixes && writePrefixes == other.writePrefixes

    override fun hashCode(): Int = (31 * label.hashCode() + readPrefixes.hashCode()) * 31 + writePrefixes.hashCode()

}
