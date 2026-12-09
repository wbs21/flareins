package com.rrajath.grove.ui.nav

import com.rrajath.grove.capturefeature.capture.CaptureLinks
import com.rrajath.grove.taskeditor.ui.vault.NoteRef
import com.rrajath.grove.widgetfeature.widget.WidgetLinks
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The feature modules build a few deep links themselves so they do not import
 * :app's navigation code. Keep those builders byte-for-byte aligned with the
 * app's [DeepLinks]/[Routes]; a route change that only updates one side would
 * otherwise silently break capture links, widgets and shared URLs.
 */
class FeatureDeepLinkContractTest {

    @Test
    fun `widget links match the app navigation contracts`() {
        assertEquals(DeepLinks.agenda(), WidgetLinks.agenda())
        assertEquals(DeepLinks.capture(), WidgetLinks.capture())
        assertEquals(DeepLinks.search("a b & c/d"), WidgetLinks.search("a b & c/d"))

        val file = "folder/Note #1.org"
        val line = 42
        assertEquals(
            DeepLinks.note(
                Routes.encode(NoteRef(file, line).encode()),
                mode = "read",
                isNew = false,
            ),
            WidgetLinks.note(file, line),
        )
    }

    @Test
    fun `capture template links match the app navigation contract`() {
        val template = "My Template / #1"
        assertEquals(DeepLinks.captureTemplate(template), CaptureLinks.captureTemplate(template))
    }
}
