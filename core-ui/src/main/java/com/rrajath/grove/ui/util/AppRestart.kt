package com.rrajath.grove.coreui.ui.util

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Process

/**
 * Closes the process after a vault-root change. GroveApplication builds its
 * stores/engines lazily, so reopening from the launcher must start a fresh
 * process; a plain Activity recreate would keep the old root alive.
 */
fun Context.closeApp() {
    findActivity()?.finishAffinity()
    Process.killProcess(Process.myPid())
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
