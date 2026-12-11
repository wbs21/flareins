package com.rrajath.grove.coreorg.index

import java.util.concurrent.ConcurrentHashMap

/**
 * A UI-facing snapshot of the rebuildable outline index.
 *
 * This deliberately contains no Room annotations: editor and picker modules can
 * consume it without taking a dependency on `:core-data`. The Room-backed
 * implementation in `:app` adapts its entities into these plain values.
 */
data class OutlineNotebook(
    val fileName: String,
    val title: String?,
    val noteCount: Int,
)

/** One indexed heading location. [orgId] is null when the heading has no `:ID:`. */
data class OutlineHeading(
    val fileName: String,
    val lineIndex: Int,
    val level: Int,
    val title: String,
    val orgId: String? = null,
)

/**
 * One consistent read of the notebook + heading tables. [derived] memoizes
 * expensive picker indexes until the underlying index changes.
 */
class OutlineSnapshot(
    val notebooks: List<OutlineNotebook>,
    /** Ordered by `(fileName, lineIndex)`. */
    val headings: List<OutlineHeading>,
) {
    private val memo = ConcurrentHashMap<Any, Any>()

    @Suppress("UNCHECKED_CAST")
    fun <T : Any> derived(key: Any, build: (OutlineSnapshot) -> T): T =
        memo[key] as T? ?: build(this).let { memo.putIfAbsent(key, it) as T? ?: it }
}
