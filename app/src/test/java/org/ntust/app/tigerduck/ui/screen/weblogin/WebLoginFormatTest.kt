package org.ntust.app.tigerduck.ui.screen.weblogin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.ntust.app.tigerduck.weblogin.WebClient
import java.util.Locale

/** How the sign-in page writes what the browser told the backend. */
class WebLoginFormatTest {
    private fun client(
        browser: String? = null,
        os: String? = null,
        city: String? = null,
        region: String? = null,
        country: String? = null,
        network: String? = null,
    ) = WebClient(browser, os, city, region, country, null, null, network)

    @Test
    fun `the device is the browser on its system, or an unknown browser`() {
        assertEquals("Chrome on macOS", WebLoginFormat.device(client(browser = "Chrome", os = "macOS")))
        assertEquals("Safari", WebLoginFormat.device(client(browser = "Safari")))
        assertEquals("Unknown browser on Windows", WebLoginFormat.device(client(os = "Windows")))
        assertEquals("Unknown browser", WebLoginFormat.device(client()))
    }

    @Test
    fun `an IPv4 network hides its last part, and an IPv6 one shows its prefix as given`() {
        assertEquals("203.0.113.x", WebLoginFormat.network("203.0.113.0/24"))
        assertEquals("127.0.0.x", WebLoginFormat.network("127.0.0.0/24"))
        assertEquals("2001:db8:1234::/48", WebLoginFormat.network("2001:db8:1234::/48"))
        assertEquals("Unknown", WebLoginFormat.network(null))
    }

    @Test
    fun `the place is the city, the region and the country by its name in the app's language`() {
        val taipei = client(city = "Taipei", region = "Taipei City", country = "TW")
        assertEquals("Taipei, Taipei City, Taiwan", WebLoginFormat.place(taipei, Locale.ENGLISH))
        assertEquals("Taipei, Taipei City, 日本", WebLoginFormat.place(taipei.copy(country = "JP"), Locale.JAPANESE))
        assertEquals("Japan", WebLoginFormat.place(client(country = "JP"), Locale.ENGLISH))
        assertEquals("Tokyo, Japan", WebLoginFormat.place(client(city = "Tokyo", region = "Tokyo", country = "JP"), Locale.ENGLISH))
    }

    @Test
    fun `no city, region or country is an unknown location`() {
        assertEquals("Location unknown", WebLoginFormat.place(client(network = "203.0.113.0/24"), Locale.ENGLISH))
    }

    @Test
    fun `Taiwan is called Taiwan in every locale, whatever the device's own names say`() {
        // Some phones sold in China rename it in their system's locale data; the page never asks them.
        for (locale in listOf(Locale.ENGLISH, Locale.TAIWAN, Locale.CHINA, Locale.SIMPLIFIED_CHINESE, Locale.JAPAN, Locale.ROOT)) {
            assertEquals("$locale", WebLoginCopy.TAIWAN, WebLoginFormat.countryName("TW", locale))
            assertEquals("$locale", WebLoginCopy.TAIWAN, WebLoginFormat.countryName("tw", locale))
        }
        assertEquals("Taipei, Taipei City, ${WebLoginCopy.TAIWAN}", WebLoginFormat.place(client(city = "Taipei", region = "Taipei City", country = "TW"), Locale.CHINA))
    }

    @Test
    fun `Hong Kong and Macau go by their short names, not the long ones the locale data gives`() {
        for (locale in listOf(Locale.ENGLISH, Locale.TAIWAN, Locale.CHINA, Locale.JAPAN)) {
            assertEquals("$locale", WebLoginCopy.HONG_KONG, WebLoginFormat.countryName("HK", locale))
            assertEquals("$locale", WebLoginCopy.MACAU, WebLoginFormat.countryName("mo", locale))
        }
        assertEquals("China", WebLoginFormat.countryName("CN", Locale.ENGLISH))
    }

    @Test
    fun `a country code Java does not know is shown as sent`() {
        assertEquals("Q1", WebLoginFormat.countryName("Q1", Locale.ENGLISH))
    }

    @Test
    fun `the map's label is the city, else the region, else the country`() {
        assertEquals("Taipei", WebLoginFormat.mapLabel(client(city = "Taipei", region = "Taipei City", country = "TW"), Locale.ENGLISH))
        assertEquals("Taipei City", WebLoginFormat.mapLabel(client(region = "Taipei City", country = "TW"), Locale.ENGLISH))
        assertEquals("Taiwan", WebLoginFormat.mapLabel(client(country = "TW"), Locale.ENGLISH))
        assertNull(WebLoginFormat.mapLabel(client(), Locale.ENGLISH))
    }

    @Test
    fun `the countdown reads minutes and seconds`() {
        assertEquals("2:00", WebLoginFormat.countdown(120))
        assertEquals("1:05", WebLoginFormat.countdown(65))
        assertEquals("0:00", WebLoginFormat.countdown(-3))
    }
}
