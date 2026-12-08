package com.flareins.app.lan

import com.flareins.app.data.NotesSyncSettings
import com.flareins.engine.Engine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.io.File

@RunWith(RobolectricTestRunner::class)
class LanServiceInitTest {

    @Test
    fun `construction is safe with an eagerly running persistence scope`() {
        val context = RuntimeEnvironment.getApplication()
        val root = File(context.cacheDir, "lan-init-${System.nanoTime()}").apply { mkdirs() }
        val engine = Engine(
            vaultRoot = File(root, "vault"),
            indexFile = File(root, "index/index.sqlite"),
        )
        try {
            // Unconfined runs the initial conflict load inline from init, which
            // used to execute before _conflicts was constructed.
            val service = LanService(
                context = context,
                engineProvider = { engine },
                settings = NotesSyncSettings(context),
                persistenceScope = CoroutineScope(Dispatchers.Unconfined),
            )
            assertTrue(service.conflicts.value.isEmpty())
            service.stopDiscovery()
        } finally {
            engine.close()
            root.deleteRecursively()
        }
    }
}
