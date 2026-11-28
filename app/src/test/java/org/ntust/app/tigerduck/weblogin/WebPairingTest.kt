package org.ntust.app.tigerduck.weblogin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant

/** A1's and A2's answer, as the backend's `docs/web-sessions.md` writes it. */
class WebPairingTest {

    @Test
    fun `an answer gives the number, the browser, the place, the point and the times`() {
        // As the local test backend answers A1.
        val pairing = WebPairing.parse(
            """{"confirmation_number": "0420",
                "client": {"browser": "Chrome", "os": "macOS", "city": "Taipei", "region": "Taipei City",
                           "country": "TW", "network": "127.0.0.0/24", "latitude": 25.0, "longitude": 121.5},
                "created_at": "2026-11-29T08:00:00+00:00", "expires_at": "2026-11-29T08:02:00.123456+00:00",
                "expires_in": 118}""",
        )
        assertEquals("0420", pairing.confirmationNumber)
        assertEquals(
            WebClient("Chrome", "macOS", "Taipei", "Taipei City", "TW", 25.0, 121.5, "127.0.0.0/24"),
            pairing.client,
        )
        assertEquals(Instant.parse("2026-11-29T08:00:00Z"), pairing.createdAt)
        assertEquals(Instant.parse("2026-11-29T08:02:00.123456Z"), pairing.expiresAt)
        assertEquals(118L, pairing.expiresIn)
    }

    @Test
    fun `nulls, a point out of range and a time that does not read are left out`() {
        val pairing = WebPairing.parse(
            """{"confirmation_number": "0001",
                "client": {"browser": null, "os": null, "city": null, "region": null, "country": null,
                           "network": null, "latitude": 91, "longitude": null},
                "created_at": "yesterday", "expires_at": null}""",
        )
        assertEquals(WebClient(null, null, null, null, null, null, null, null), pairing.client)
        assertNull(pairing.createdAt)
        assertNull(pairing.expiresAt)
        assertNull(pairing.expiresIn)
    }

    @Test
    fun `an answer before the point was added has no point`() {
        val pairing = WebPairing.parse("""{"confirmation_number": "1234", "client": {"browser": "Edge", "os": "Windows"}}""")
        assertNull(pairing.client.latitude)
        assertNull(pairing.client.longitude)
    }

    @Test(expected = WebPairingFormatException::class)
    fun `a page that is no pairing is refused`() {
        WebPairing.parse("<html>Bad gateway</html>")
    }

    @Test(expected = WebPairingFormatException::class)
    fun `an answer without its number is refused`() {
        WebPairing.parse("""{"client": {}}""")
    }
}
