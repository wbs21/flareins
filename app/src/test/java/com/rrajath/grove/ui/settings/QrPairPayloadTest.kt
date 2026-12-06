package com.rrajath.grove.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class QrPairPayloadTest {

    @Test
    fun `parses the desktop pairing payload`() {
        val payload = parseQrPairPayload(
            "flareins://pair?v=1&host=192.168.1.20&port=18190" +
                "&name=FlareIns+on+Mac&code=qr-abcdefghijkl",
        )

        assertEquals("192.168.1.20", payload?.host)
        assertEquals(18190, payload?.port)
        assertEquals("FlareIns on Mac", payload?.name)
        assertEquals("qr-abcdefghijkl", payload?.code)
    }

    @Test
    fun `defaults the device name to the host`() {
        val payload = parseQrPairPayload(
            "flareins://pair?host=10.0.0.5&port=8080&code=qr-abcdefghijkl",
        )

        assertEquals("10.0.0.5", payload?.name)
    }

    @Test
    fun `rejects public hosts and invalid ports`() {
        assertNull(
            parseQrPairPayload(
                "flareins://pair?host=8.8.8.8&port=18190&code=qr-abcdefghijkl",
            ),
        )
        assertNull(
            parseQrPairPayload(
                "flareins://pair?host=192.168.1.20&port=0&code=qr-abcdefghijkl",
            ),
        )
        assertNull(
            parseQrPairPayload(
                "flareins://pair?host=192.168.1.20&port=70000&code=qr-abcdefghijkl",
            ),
        )
    }

    @Test
    fun `accepts every RFC1918 range`() {
        listOf("10.1.2.3", "172.16.0.1", "172.31.255.254", "192.168.0.1").forEach { host ->
            val payload = parseQrPairPayload(
                "flareins://pair?host=$host&port=18190&code=qr-abcdefghijkl",
            )
            assertEquals(host, payload?.host)
        }
        assertNull(
            parseQrPairPayload(
                "flareins://pair?host=172.32.0.1&port=18190&code=qr-abcdefghijkl",
            ),
        )
        assertNull(
            parseQrPairPayload(
                "flareins://pair?host=169.254.1.1&port=18190&code=qr-abcdefghijkl",
            ),
        )
    }

    @Test
    fun `rejects unknown versions, schemes and short codes`() {
        assertNull(
            parseQrPairPayload(
                "flareins://pair?v=2&host=192.168.1.20&port=18190&code=qr-abcdefghijkl",
            ),
        )
        assertNull(
            parseQrPairPayload(
                "https://pair?host=192.168.1.20&port=18190&code=qr-abcdefghijkl",
            ),
        )
        assertNull(
            parseQrPairPayload(
                "flareins://pair?host=192.168.1.20&port=18190&code=short",
            ),
        )
    }
}
