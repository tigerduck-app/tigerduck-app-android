package org.ntust.app.tigerduck.ui.screen.weblogin

import org.ntust.app.tigerduck.weblogin.WebClient
import java.util.IllformedLocaleException
import java.util.Locale

/** How the sign-in page writes what the browser told the backend. */
internal object WebLoginFormat {
    private val IPV4_NETWORK = Regex("""(\d{1,3}\.\d{1,3}\.\d{1,3})\.0/24""")

    /** "Chrome on macOS", the browser alone, or "Unknown browser" (on its system, when known). */
    fun device(client: WebClient): String {
        val browser = client.browser ?: WebLoginCopy.UNKNOWN_BROWSER
        return client.os?.let { WebLoginCopy.browserOn(browser, it) } ?: browser
    }

    /**
     * The browser's network: an IPv4 /24 as its address with the last part hidden,
     * `203.0.113.0/24` as `203.0.113.x`, and anything else, an IPv6 /48 above all, as given.
     */
    fun network(network: String?): String {
        network ?: return WebLoginCopy.UNKNOWN
        return IPV4_NETWORK.matchEntire(network)?.let { "${it.groupValues[1]}.x" } ?: network
    }

    /** City, region and country, the country by its name in [locale]; "Location unknown" for none. */
    fun place(client: WebClient, locale: Locale): String {
        val parts = listOfNotNull(client.city, client.region, client.country?.let { countryName(it, locale) })
        // A city that is also its region's name ("Tokyo, Tokyo") is written once.
        return parts.distinct().joinToString(", ").ifEmpty { WebLoginCopy.LOCATION_UNKNOWN }
    }

    /** What the map's dot is labelled with: the city, else the region, else the country; null for none. */
    fun mapLabel(client: WebClient, locale: Locale): String? =
        client.city ?: client.region ?: client.country?.let { countryName(it, locale) }

    /**
     * [code]'s name in [locale], as `JP` is "Japan" in English; the code itself for one Java does not know.
     * Taiwan is always [WebLoginCopy.TAIWAN], never the device's name for it.
     */
    fun countryName(code: String, locale: Locale): String {
        if (code.equals("TW", ignoreCase = true)) return WebLoginCopy.TAIWAN
        val region = try {
            Locale.Builder().setRegion(code).build()
        } catch (_: IllformedLocaleException) {
            return code
        }
        return region.getDisplayCountry(locale).takeIf { it.isNotBlank() } ?: code
    }

    /** [seconds] left as `1:05`. */
    fun countdown(seconds: Long): String {
        val left = seconds.coerceAtLeast(0)
        return "%d:%02d".format(Locale.ROOT, left / 60, left % 60)
    }
}
