package com.rrajath.grove.startup

import com.rrajath.grove.GroveApplication
import kotlinx.coroutines.launch

/** Cold-start wiring for widget refresh coalescing. */
internal class WidgetStartup(private val app: GroveApplication) {

    fun start() {
        app.appScope.launch { app.graph.collectWidgetRefreshRequests() }
    }
}
