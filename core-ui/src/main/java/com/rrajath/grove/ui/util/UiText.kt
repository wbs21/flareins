package com.rrajath.grove.coreui.ui.util

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import com.rrajath.grove.coremodel.ui.util.UiText

/** Resolves against [context]'s resources: for receivers, workers, notifications and Glance. */
fun UiText.resolve(context: Context): String = when (this) {
    is UiText.Raw -> value
    is UiText.Res -> if (args.isEmpty()) context.getString(id) else context.getString(id, *resolveArgs(context))
    is UiText.Plural -> context.resources.getQuantityString(id, count, *resolveArgs(context))
}

/** Resolves in a composable; recomposes with the current configuration's resources. */
@Composable
@ReadOnlyComposable
fun UiText.asString(): String {
    LocalResources.current // read so a configuration change re-resolves
    return resolve(LocalContext.current)
}

private fun UiText.resolveArgs(context: Context): Array<Any> {
    val raw = when (this) {
        is UiText.Res -> args
        is UiText.Plural -> args
        is UiText.Raw -> emptyList()
    }
    return raw.map { if (it is UiText) it.resolve(context) else it }.toTypedArray()
}
