package com.flareins.app.data

import com.flareins.engine.Engine
import java.io.File

/**
 * Where sync-internal safety copies live. Local vaults keep them beside the
 * notes (`.flareins/`), preserving the original layout; SAF vaults use the
 * app-private state directory because the user's tree should only contain
 * notes and attachments.
 */
object SyncStateDirs {
    fun root(engine: Engine, filesDir: File): File =
        if (engine.vault.isLocal) File(engine.vault.root, ".flareins")
        else File(filesDir, "flareins/sync-state")
}
