package com.rrajath.grove.capturefeature.capture

import java.net.URLEncoder

/**
 * The capture feature's shareable deep links. The app owns the navigation
 * graph; this only builds the same `bloom://capture/{template}` URIs that the
 * shortcut/widget entry points route to.
 */
object CaptureLinks {
    const val SCHEME = "bloom"

    /** [templateId] is a template id or a name slug (see [templateSlug]). */
    fun captureTemplate(templateId: String): String =
        "$SCHEME://capture/" + URLEncoder.encode(templateId, "UTF-8").replace("+", "%20")
}
