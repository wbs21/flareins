package com.rrajath.grove.coreorg.org

import java.security.MessageDigest

/**
 * Stable text form used to break ties in record-level sync. Both the Android
 * client and the desktop plugin must normalize and hash identically, otherwise
 * concurrent edits can bounce between devices.
 */
object CanonicalContent {
    /** LF line endings, trailing whitespace removed, no trailing blank lines, one final LF. */
    fun normalize(text: String): String {
        val lines = text.replace("\r\n", "\n")
            .replace('\r', '\n')
            .split('\n')
            .map { it.trimEnd() }
        val end = lines.indexOfLast { it.isNotEmpty() }
        if (end < 0) return ""
        return lines.subList(0, end + 1).joinToString("\n") + "\n"
    }

    fun sha256(text: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(normalize(text).toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    /** Lexicographic ordering of the canonical hash; smaller wins. */
    fun sortedFirst(a: String, b: String): String {
        val left = normalize(a)
        val right = normalize(b)
        if (left == right) return left
        return if (sha256(left) <= sha256(right)) left else right
    }
}
