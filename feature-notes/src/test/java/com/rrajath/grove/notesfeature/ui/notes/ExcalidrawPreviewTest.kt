package com.rrajath.grove.notesfeature.ui.notes

import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class ExcalidrawPreviewTest {

    @Test
    fun `maps an excalidraw note to the companion svg sidecar`() {
        assertEquals(
            "attachments/excalidraw-previews/Excalidraw/test.svg",
            excalidrawPreviewPath("Excalidraw/test.excalidraw.md"),
        )
    }

    @Test
    fun `keeps nested folders and accepts any case`() {
        assertEquals(
            "attachments/excalidraw-previews/a/b/Plan.svg",
            excalidrawPreviewPath("a/b/Plan.EXCALIDRAW.MD"),
        )
        assertEquals(
            "attachments/excalidraw-previews/root.svg",
            excalidrawPreviewPath("/root.excalidraw.md"),
        )
    }

    @Test
    fun `ignores ordinary notes and traversal`() {
        assertNull(excalidrawPreviewPath("notes/plain.md"))
        assertNull(excalidrawPreviewPath("../evil.excalidraw.md"))
        assertNull(excalidrawPreviewPath("a/../evil.excalidraw.md"))
        assertNull(excalidrawPreviewPath(".excalidraw.md"))
    }

    @Test
    fun `detects svg documents but not bitmaps`() {
        assertTrue(isSvgDocument("<?xml version=\"1.0\"?><svg xmlns=\"http://www.w3.org/2000/svg\"/>".toByteArray()))
        assertTrue(isSvgDocument("\n  <svg width=\"10\" height=\"10\"/>".toByteArray()))
        assertFalse(isSvgDocument(byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte())))
    }

    @Test
    fun `rasterises the svg subset the companion plugin emits`() {
        val svg = """
            <svg xmlns="http://www.w3.org/2000/svg" width="200" height="100" viewBox="0 0 200 100">
              <rect x="10" y="10" width="80" height="40" fill="#ff0000"/>
              <polyline points="0,0 20,20 40,0" fill="none" stroke="#000" stroke-width="2"/>
              <text x="20" y="80" font-size="14">hi</text>
            </svg>
        """.trimIndent()
        val image = decodeSvgImage(svg.toByteArray())
        assertEquals(200, image?.width)
        assertEquals(100, image?.height)
    }

    @Test
    fun `samples oversized svg documents down to the requested bound`() {
        val svg = """<svg xmlns="http://www.w3.org/2000/svg" width="4000" height="2000"/>"""
        val image = decodeSvgImage(svg.toByteArray(), maxPx = 1000)
        assertEquals(1000, image?.width)
        assertEquals(500, image?.height)
    }
}
