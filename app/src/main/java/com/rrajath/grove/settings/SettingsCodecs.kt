package com.rrajath.grove.settings

import com.rrajath.grove.coremodel.settings.GroveSettings
import java.time.LocalTime

/*
 * Storage encodings for the few settings slots that hold more than a scalar.
 * Kept as top-level internal helpers so they can be unit-tested directly and
 * the repository reads as a mapping table.
 */

/** `;`-joined directory paths; `;` can't appear in a path, `/` is the separator. */
internal fun decodeFolderSet(raw: String?): Set<String> =
    raw?.split(';')?.filter { it.isNotEmpty() }?.toSet() ?: emptySet()

/** `;`-joined token set (feature ids); tokens never contain `;`. */
internal fun decodeStringSet(raw: String?): Set<String> =
    raw?.split(';')?.filter { it.isNotEmpty() }?.toSet() ?: emptySet()

internal fun decodeTime(raw: String?): LocalTime =
    raw?.let { runCatching { LocalTime.parse(it) }.getOrNull() } ?: GroveSettings.DEFAULT_REMINDER_TIME

internal fun encodeTime(time: LocalTime): String = time.toString()

internal fun decodeModes(raw: String?): Map<String, String> =
    raw?.split(';')
        ?.mapNotNull { entry ->
            val eq = entry.lastIndexOf('=')
            if (eq <= 0) null else entry.substring(0, eq) to entry.substring(eq + 1)
        }
        ?.toMap()
        ?: emptyMap()

internal fun encodeModes(map: Map<String, String>): String =
    map.entries.joinToString(";") { "${it.key}=${it.value}" }
