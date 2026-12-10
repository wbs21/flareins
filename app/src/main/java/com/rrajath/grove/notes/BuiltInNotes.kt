package com.rrajath.grove.notes

import android.content.Context
import com.flareins.engine.Engine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Ships the Obsidian sync guide as a normal note in the notes vault. It is
 * written only once: deleting or editing it afterwards is the user's choice and
 * an app update must not resurrect or overwrite it.
 */
object BuiltInNotes {

    // i18n: built-in note file name, not UI copy
    private const val GUIDE_PATH = "Obsidian-同步指南.md"
    private const val ASSET_DIR = "flareins-guide"
    private const val PREFS = "flareins_builtin_notes"
    private const val KEY_GUIDE_SEEDED = "obsidian_guide_seeded"

    private val seedLock = Mutex()

    suspend fun ensureGuide(context: Context, engine: Engine) {
        val appContext = context.applicationContext
        val prefs = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getBoolean(KEY_GUIDE_SEEDED, false)) return

        seedLock.withLock {
            if (prefs.getBoolean(KEY_GUIDE_SEEDED, false)) return@withLock
            withContext(Dispatchers.IO) {
                seedGuide(appContext, engine)
                // Mark it only once the guide really exists. If the asset was
                // unavailable (e.g. a broken install), retry on the next launch.
                if (engine.vault.exists(GUIDE_PATH)) {
                    prefs.edit().putBoolean(KEY_GUIDE_SEEDED, true).apply()
                }
            }
        }
    }

    private fun seedGuide(context: Context, engine: Engine) {
        if (engine.vault.exists(GUIDE_PATH)) return

        val assets = context.assets
        val markdown = runCatching {
            assets.open("$ASSET_DIR/guide.md").bufferedReader().use { it.readText() }
        }.getOrNull() ?: return
        if (!engine.createNoteIfAbsent(GUIDE_PATH, markdown)) return

        assets.list(ASSET_DIR)
            .orEmpty()
            .filter { it.endsWith(".png", ignoreCase = true) }
            .forEach { fileName ->
                val target = "attachments/$ASSET_DIR/$fileName"
                if (engine.vault.exists(target)) return@forEach
                runCatching {
                    assets.open("$ASSET_DIR/$fileName").use { input ->
                        engine.importAsset(
                            input = input,
                            path = target,
                            name = fileName,
                            mime = "image/png",
                            linkedFrom = GUIDE_PATH,
                        )
                    }
                }
            }
        engine.reconcile()
    }
}
