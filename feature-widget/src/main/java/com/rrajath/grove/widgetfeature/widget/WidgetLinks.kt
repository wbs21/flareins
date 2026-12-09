package com.rrajath.grove.widgetfeature.widget

import java.net.URLEncoder

/**
 * The app deep links the widgets open, built locally so this module doesn't
 * import `:app`'s `DeepLinks`/`Routes`. The paths and encoding match them
 * exactly (`bloom://capture`, `bloom://agenda`, `bloom://search?q=…`, and the
 * note route's `file@line` id), so the app's NavHost handles these unchanged.
 */
object WidgetLinks {
    private const val SCHEME = "bloom"

    fun capture(): String = "$SCHEME://capture"

    fun agenda(): String = "$SCHEME://agenda"

    fun search(query: String): String = "$SCHEME://search?q=${encode(query)}"

    fun note(fileName: String, lineIndex: Int): String =
        "$SCHEME://note/${encode("$fileName@$lineIndex")}?mode=read&isNew=false"

    // Same rule as Routes.encode: spaces become %20, which Uri.decode round-trips.
    private fun encode(id: String): String = URLEncoder.encode(id, "UTF-8").replace("+", "%20")
}
