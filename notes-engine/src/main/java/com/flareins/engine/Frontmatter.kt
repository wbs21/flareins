package com.flareins.engine

/**
 * YAML frontmatter as raw lines plus derived fields.
 * Unknown keys are preserved verbatim and in original order; we only add/replace our own fields.
 */
data class Frontmatter(val lines: List<String> = emptyList()) {

    val tags: List<String> get() = listValue("tags")
    val aliases: List<String> get() = listValue("aliases")
    val created: String? get() = scalarValue("created")
    val deleted: Boolean get() = boolValue("deleted")
    val deletedAt: String? get() = scalarValue("deletedAt")

    /** Splits a document into frontmatter and body. Malformed / missing frontmatter yields empty. */
    companion object {
        fun split(text: String): Pair<Frontmatter, String> {
            val all = text.split("\n")
            val first = all.firstOrNull()?.trim() ?: return Frontmatter() to text
            if (first != "---") return Frontmatter() to text

            var index = 1
            var foundEnd = false
            val fmLines = mutableListOf<String>()
            while (index < all.size) {
                val trimmed = all[index].trim()
                if (trimmed == "---" || trimmed == "...") {
                    foundEnd = true
                    index++
                    break
                }
                fmLines.add(all[index])
                index++
            }
            if (!foundEnd) return Frontmatter() to text
            val body = all.drop(index).joinToString("\n")
            return Frontmatter(fmLines) to body
        }
    }

    fun scalarValue(key: String): String? {
        for (line in lines) {
            val trimmed = line.trim()
            if (!trimmed.startsWith("$key:")) continue
            var value = trimmed.drop(key.length + 1).trim()
            if (value.length >= 2 &&
                ((value.startsWith("\"") && value.endsWith("\"")) ||
                    (value.startsWith("'") && value.endsWith("'")))
            ) {
                value = value.drop(1).dropLast(1)
            }
            return value.ifEmpty { null }
        }
        return null
    }

    fun listValue(key: String): List<String> {
        for ((index, line) in lines.withIndex()) {
            val trimmed = line.trim()
            if (!trimmed.startsWith("$key:")) continue
            val inline = trimmed.drop(key.length + 1).trim()
            if (inline.startsWith("[") && inline.endsWith("]")) {
                return inline.drop(1).dropLast(1)
                    .split(",")
                    .map { it.trim().trim('\'', '"') }
                    .filter { it.isNotEmpty() }
            }
            if (inline.isNotEmpty()) return listOf(inline)
            // YAML block list: following indented "- item" lines.
            val items = mutableListOf<String>()
            var cursor = index + 1
            while (cursor < lines.size) {
                val next = lines[cursor].trim()
                when {
                    next.startsWith("- ") -> {
                        items.add(next.drop(2).trim())
                        cursor++
                    }
                    next.isEmpty() -> cursor++
                    else -> break
                }
            }
            return items
        }
        return emptyList()
    }

    fun boolValue(key: String): Boolean {
        val value = scalarValue(key)?.lowercase() ?: return false
        return value == "true" || value == "yes" || value == "1"
    }

    /** Returns a new frontmatter with `key` set, replaced in place if present, or appended. */
    fun withField(key: String, value: String?): Frontmatter {
        val result = lines.toMutableList()
        val occurrences = result.indices.filter { result[it].trim().startsWith("$key:") }
        if (occurrences.isEmpty()) {
            if (value != null) result.add("$key: $value")
            return Frontmatter(result)
        }
        val keep = occurrences.first()
        if (value != null) {
            val line = result[keep]
            val leading = line.takeWhile { it.isWhitespace() }
            val trimmed = line.trim()
            val comment = trimmed.indexOf(" #").takeIf { it >= 0 }
                ?.let { trimmed.substring(it) } ?: ""
            result[keep] = "$leading$key: $value$comment"
        }
        occurrences.drop(1).reversed().forEach { result.removeAt(it) }
        if (value == null) result.removeAt(keep)
        return Frontmatter(result)
    }

    val blockText: String
        get() = if (lines.isEmpty()) "" else "---\n" + lines.joinToString("\n") + "\n---\n"
}
