package com.rrajath.grove.clock

import android.content.Context
import androidx.core.content.edit
import com.rrajath.grove.coreorg.clock.ClockId
import com.rrajath.grove.coreorg.clock.ClockStartSeconds
import java.time.LocalDateTime

/**
 * [ClockStartSeconds.Store] backed by a private SharedPreferences file.
 *
 * Lives in the app module so `:core-org` stays free of Android types; the
 * domain only knows the [ClockStartSeconds.Store] interface.
 */
class PrefsClockStartStore(context: Context) : ClockStartSeconds.Store {

    private val prefs = context.getSharedPreferences("clock_start_seconds", Context.MODE_PRIVATE)

    override fun load(): Map<ClockId, LocalDateTime> = prefs.all.mapNotNull { (key, value) ->
        val sep = key.lastIndexOf(SEP)
        if (sep < 0 || value !is String) return@mapNotNull null
        val start = runCatching { LocalDateTime.parse(key.substring(sep + 1)) }.getOrNull() ?: return@mapNotNull null
        val exact = runCatching { LocalDateTime.parse(value) }.getOrNull() ?: return@mapNotNull null
        ClockId(key.substring(0, sep), start) to exact
    }.toMap()

    override fun save(entries: Map<ClockId, LocalDateTime>) {
        prefs.edit {
            clear()
            entries.forEach { (id, at) -> putString(id.fileName + SEP + id.start, at.toString()) }
        }
    }

    private companion object {
        // i18n: a storage key separator, never shown
        const val SEP = '\u0000'
    }
}
