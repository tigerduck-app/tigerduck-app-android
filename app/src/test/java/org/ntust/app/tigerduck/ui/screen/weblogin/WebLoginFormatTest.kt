package org.ntust.app.tigerduck.ui.screen.weblogin

import android.app.Application
import android.content.res.Configuration
import androidx.annotation.StringRes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.weblogin.WebClient
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.Locale

/** How the sign-in page writes what the browser told the backend, in the app's English. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "en")
class WebLoginFormatTest {
    private val context = RuntimeEnvironment.getApplication()
    private val strings: (Int) -> String = context::getString

    private fun text(@StringRes id: Int, vararg args: Any) = context.getString(id, *args)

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
        val unknown = text(R.string.web_login_unknown_browser)
        val onSystem = R.string.web_login_browser_on_system
        assertEquals(text(onSystem, "Chrome", "macOS"), WebLoginFormat.device(client(browser = "Chrome", os = "macOS"), strings))
        assertEquals("Safari", WebLoginFormat.device(client(browser = "Safari"), strings))
        assertEquals(text(onSystem, unknown, "Windows"), WebLoginFormat.device(client(os = "Windows"), strings))
        assertEquals(unknown, WebLoginFormat.device(client(), strings))
    }

    @Test
    fun `an IPv4 network hides its last part, and an IPv6 one shows its prefix as given`() {
        assertEquals("203.0.113.x", WebLoginFormat.network("203.0.113.0/24", strings))
        assertEquals("127.0.0.x", WebLoginFormat.network("127.0.0.0/24", strings))
        assertEquals("2001:db8:1234::/48", WebLoginFormat.network("2001:db8:1234::/48", strings))
        assertEquals(text(R.string.web_login_unknown), WebLoginFormat.network(null, strings))
    }

    @Test
    fun `the place is the city, the region and the country by its name in the app's language`() {
        val taipei = client(city = "Taipei", region = "Taipei City", country = "TW")
        assertEquals("Taipei, Taipei City, ${text(R.string.web_login_country_taiwan)}", WebLoginFormat.place(taipei, Locale.ENGLISH, strings))
        assertEquals("Taipei, Taipei City, 日本", WebLoginFormat.place(taipei.copy(country = "JP"), Locale.JAPANESE, strings))
        assertEquals("Japan", WebLoginFormat.place(client(country = "JP"), Locale.ENGLISH, strings))
        assertEquals("Tokyo, Japan", WebLoginFormat.place(client(city = "Tokyo", region = "Tokyo", country = "JP"), Locale.ENGLISH, strings))
    }

    @Test
    fun `no city, region or country is an unknown location`() {
        assertEquals(text(R.string.web_login_location_unknown), WebLoginFormat.place(client(network = "203.0.113.0/24"), Locale.ENGLISH, strings))
    }

    @Test
    fun `Taiwan is called by its key in every locale, whatever the device's own names say`() {
        // Some phones sold in China rename it in their system's locale data; the page never asks them.
        val taiwan = text(R.string.web_login_country_taiwan)
        for (locale in listOf(Locale.ENGLISH, Locale.TAIWAN, Locale.CHINA, Locale.SIMPLIFIED_CHINESE, Locale.JAPAN, Locale.ROOT)) {
            assertEquals("$locale", taiwan, WebLoginFormat.countryName("TW", locale, strings))
            assertEquals("$locale", taiwan, WebLoginFormat.countryName("tw", locale, strings))
        }
        val taipei = client(city = "Taipei", region = "Taipei City", country = "TW")
        assertEquals("Taipei, Taipei City, $taiwan", WebLoginFormat.place(taipei, Locale.CHINA, strings))
    }

    @Test
    fun `Hong Kong and Macau go by their keys' short names, not the long ones the locale data gives`() {
        for (locale in listOf(Locale.ENGLISH, Locale.TAIWAN, Locale.CHINA, Locale.JAPAN)) {
            assertEquals("$locale", text(R.string.web_login_country_hong_kong), WebLoginFormat.countryName("HK", locale, strings))
            assertEquals("$locale", text(R.string.web_login_country_macau), WebLoginFormat.countryName("mo", locale, strings))
        }
        assertEquals("China", WebLoginFormat.countryName("CN", Locale.ENGLISH, strings))
    }

    @Test
    fun `Taiwan, Hong Kong and Macau are named by their keys in the app's language`() {
        val keys = mapOf(
            "TW" to R.string.web_login_country_taiwan,
            "HK" to R.string.web_login_country_hong_kong,
            "MO" to R.string.web_login_country_macau,
        )
        // Traditional Chinese, Simplified Chinese, Japanese and English, each as the app would be set to it.
        val languages = listOf(Locale.TAIWAN, Locale.SIMPLIFIED_CHINESE, Locale.JAPAN, Locale.ENGLISH)
        val names = languages.associateWith { language ->
            val app = context.createConfigurationContext(Configuration(context.resources.configuration).apply { setLocale(language) })
            keys.map { (code, key) ->
                WebLoginFormat.countryName(code, language, app::getString).also { assertEquals("$code in $language", app.getString(key), it) }
            }
        }
        // Each language's own names: the keys were read in the app's language, not in one table for all.
        assertEquals(names.toString(), languages.size, names.values.distinct().size)
    }

    @Test
    fun `a country code Java does not know is shown as sent`() {
        assertEquals("Q1", WebLoginFormat.countryName("Q1", Locale.ENGLISH, strings))
    }

    @Test
    fun `the map's label is the city, else the region, else the country`() {
        assertEquals("Taipei", WebLoginFormat.mapLabel(client(city = "Taipei", region = "Taipei City", country = "TW"), Locale.ENGLISH, strings))
        assertEquals("Taipei City", WebLoginFormat.mapLabel(client(region = "Taipei City", country = "TW"), Locale.ENGLISH, strings))
        assertEquals(text(R.string.web_login_country_taiwan), WebLoginFormat.mapLabel(client(country = "TW"), Locale.ENGLISH, strings))
        assertNull(WebLoginFormat.mapLabel(client(), Locale.ENGLISH, strings))
    }

    @Test
    fun `the countdown reads minutes and seconds`() {
        assertEquals("2:00", WebLoginFormat.countdown(120))
        assertEquals("1:05", WebLoginFormat.countdown(65))
        assertEquals("0:00", WebLoginFormat.countdown(-3))
    }
}
