package org.ntust.app.tigerduck.ui.screen.weblogin

import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.weblogin.WebClient
import java.util.IllformedLocaleException
import java.util.Locale

/**
 * How the sign-in page writes what the browser told the backend. Its own words are read through
 * `strings` (`Resources::getString` on the page), as Settings' search reads its titles.
 */
internal object WebLoginFormat {
    private val IPV4_NETWORK = Regex("""(\d{1,3}\.\d{1,3}\.\d{1,3})\.0/24""")

    /** "Chrome on macOS", the browser alone, or "Unknown browser" (on its system, when known). */
    fun device(client: WebClient, strings: (Int) -> String): String {
        val browser = client.browser ?: strings(R.string.web_login_unknown_browser)
        return client.os?.let { strings(R.string.web_login_browser_on_system).format(browser, it) } ?: browser
    }

    /**
     * The browser's network: an IPv4 /24 as its address with the last part hidden,
     * `203.0.113.0/24` as `203.0.113.x`, and anything else, an IPv6 /48 above all, as given.
     */
    fun network(network: String?, strings: (Int) -> String): String {
        network ?: return strings(R.string.web_login_unknown)
        return IPV4_NETWORK.matchEntire(network)?.let { "${it.groupValues[1]}.x" } ?: network
    }

    /** City, region and country, the country by its name in [locale]; "Location unknown" for none. */
    fun place(client: WebClient, locale: Locale, strings: (Int) -> String): String {
        val parts = listOfNotNull(client.city, client.region, client.country?.let { countryName(it, locale, strings) })
        // A city that is also its region's name ("Tokyo, Tokyo") is written once.
        return parts.distinct().joinToString(", ").ifEmpty { strings(R.string.web_login_location_unknown) }
    }

    /** What the map's dot is labelled with: the city, else the region, else the country; null for none. */
    fun mapLabel(client: WebClient, locale: Locale, strings: (Int) -> String): String? =
        client.city ?: client.region ?: client.country?.let { countryName(it, locale, strings) }

    /**
     * [code]'s name in [locale], as `JP` is "Japan" in English; the code itself for one Java does not know.
     * Taiwan, Hong Kong and Macau are always the page's own names ([OWN_NAMES]), never the device's.
     */
    fun countryName(code: String, locale: Locale, strings: (Int) -> String): String {
        OWN_NAMES[code.uppercase(Locale.ROOT)]?.let { return strings(it) }
        val region = try {
            Locale.Builder().setRegion(code).build()
        } catch (_: IllformedLocaleException) {
            return code
        }
        return region.getDisplayCountry(locale).takeIf { it.isNotBlank() } ?: code
    }

    /**
     * The names the page writes itself: Taiwan's, as some phones sold in China rename it in their
     * locale data, and Hong Kong's and Macau's, whose locale names are the long "SAR China" ones.
     */
    private val OWN_NAMES = mapOf(
        "TW" to R.string.web_login_country_taiwan,
        "HK" to R.string.web_login_country_hong_kong,
        "MO" to R.string.web_login_country_macau,
    )

    /** [seconds] left as `1:05`. */
    fun countdown(seconds: Long): String {
        val left = seconds.coerceAtLeast(0)
        return "%d:%02d".format(Locale.ROOT, left / 60, left % 60)
    }
}
