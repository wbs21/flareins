package com.rrajath.grove.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.rrajath.grove.GroveApplication
import com.rrajath.grove.capturefeature.host.LocalCaptureHost

/**
 * Supplies the Capture feature's app-owned host without the feature module
 * ever casting the application context itself.
 */
@Composable
fun CaptureHostProvider(content: @Composable () -> Unit) {
    val app = LocalContext.current.applicationContext as? GroveApplication
    val host = remember(app) { app?.captureHost }
    if (host == null) {
        content()
    } else {
        CompositionLocalProvider(LocalCaptureHost provides host, content = content)
    }
}
