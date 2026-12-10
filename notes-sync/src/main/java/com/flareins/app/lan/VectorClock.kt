package com.flareins.app.lan

import org.json.JSONObject

/** Causal version for one device. Missing components are treated as zero. */
data class VectorClock(val clocks: Map<String, Long> = emptyMap()) {

    fun get(node: String): Long = clocks[node] ?: 0L

    /** Zero entries are removed so clocks stay compact on disk and on the wire. */
    fun with(node: String, value: Long): VectorClock {
        val updated = clocks.toMutableMap()
        if (value <= 0L) updated.remove(node) else updated[node] = value
        return VectorClock(updated)
    }

    fun increment(node: String): VectorClock = with(node, get(node) + 1L)

    fun merge(other: VectorClock): VectorClock {
        val result = clocks.toMutableMap()
        other.clocks.forEach { (node, value) ->
            if (value > (result[node] ?: 0L)) result[node] = value
        }
        return VectorClock(result)
    }

    fun leq(other: VectorClock): Boolean =
        clocks.all { (node, value) -> value <= other.get(node) }

    fun compare(other: VectorClock): VectorClockComparison {
        val nodes = clocks.keys + other.clocks.keys
        var aGreater = false
        var bGreater = false
        nodes.forEach { node ->
            val a = get(node)
            val b = other.get(node)
            if (a > b) aGreater = true
            if (b > a) bGreater = true
        }
        return when {
            aGreater && bGreater -> VectorClockComparison.CONCURRENT
            aGreater -> VectorClockComparison.A_DOMINATES
            bGreater -> VectorClockComparison.B_DOMINATES
            else -> VectorClockComparison.EQUAL
        }
    }

    /** Stable key used for conflict deduplication. */
    fun key(): String = clocks.toSortedMap().entries.joinToString("|") { "${it.key}:${it.value}" }

    fun isEmpty(): Boolean = clocks.isEmpty()

    fun toJson(): JSONObject = JSONObject().apply {
        clocks.toSortedMap().forEach { (node, value) -> put(node, value) }
    }

    companion object {
        fun from(json: JSONObject?): VectorClock {
            if (json == null) return VectorClock()
            val result = mutableMapOf<String, Long>()
            json.keys().forEach { node ->
                val value = json.optLong(node, -1L)
                if (value > 0L) result[node] = value
            }
            return VectorClock(result)
        }

        /** Component-wise minimum across peers, used for safe tombstone GC. */
        fun minimum(all: Collection<VectorClock>): VectorClock {
            if (all.isEmpty()) return VectorClock()
            val nodes = all.flatMap { it.clocks.keys }.toSet()
            val result = mutableMapOf<String, Long>()
            nodes.forEach { node ->
                val min = all.minOf { it.get(node) }
                if (min > 0L) result[node] = min
            }
            return VectorClock(result)
        }
    }
}

enum class VectorClockComparison { EQUAL, A_DOMINATES, B_DOMINATES, CONCURRENT }
