package org.ntust.app.tigerduck.network.moodle

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.ntust.app.tigerduck.shared.tls.BuiltInPins
import org.ntust.app.tigerduck.shared.tls.UnverifiedOrigin
import org.ntust.app.tigerduck.shared.tls.matching
import org.ntust.app.tigerduck.shared.tls.pinHostName

/**
 * Where Moodle is, the one home of its address: NTUST's site, which a release build always uses,
 * or, in a debug build, a developer's own Moodle ([local]), with the web service token and private
 * token kept for it ([LocalMoodleStore], written by Settings › Developer › Moodle backend or
 * `DebugMoodleReceiver`). The debug source set's `DebugMoodleSiteProvider` applies it once, as the
 * process starts and before anything reads Moodle; a release build has no caller of the switch,
 * which `MoodleSiteSwitchSourcesTest` holds, so [local] is null there for the life of the process.
 *
 * With no local Moodle, every check answers as the NTUST check it replaced did, alternate ports
 * included where that check took them (`NtustMoodleChecksTest`). A local site is matched by its
 * exact origin (https, host and port) wherever a token, key or credential goes, so none goes to
 * another port or service of the same host, and a request carries only its own token
 * ([ownsToken]). [isHost] reads a host alone, and decides no more than where a page opens.
 *
 * A local site's TLS certificate is not verified, at its exact origin alone ([unverifiedOrigin],
 * which a debug build's TLS and its WebViews read): one it made itself on an IP address needs no CA.
 * NTUST's hosts, TigerDuck's and any host a built-in pin set covers are never a local site
 * ([LocalMoodle.takesSite]). Null in a release build.
 */
object MoodleSite {
    const val NTUST_ORIGIN = "https://moodle2.ntust.edu.tw"
    const val NTUST_HOST = "moodle2.ntust.edu.tw"

    /**
     * A developer's local Moodle: its [origin], an https address with nothing after the host and
     * port, and the [token] and [privateToken] kept for it. Both are secrets, so [toString] names
     * the site alone.
     */
    class LocalMoodle(val origin: HttpUrl, val token: String, val privateToken: String?) {
        init {
            require(isOrigin(origin)) { "not an https origin" }
            require(takesSite(origin.host)) { "NTUST's, TigerDuck's or a pinned host" }
            require(token.isNotBlank()) { "no token" }
        }

        override fun toString(): String = "LocalMoodle(${originOf(origin)})"

        companion object {
            /** [site] with its tokens, or null when [site] is not an https origin or [token] is blank. */
            fun of(site: String, token: String, privateToken: String?): LocalMoodle? {
                val origin = originUrl(site) ?: return null
                if (token.isBlank()) return null
                return LocalMoodle(origin, token.trim(), privateToken?.trim()?.takeIf { it.isNotEmpty() })
            }

            /**
             * [site] as a local Moodle's origin: https, with no user, path, query or fragment, on a host
             * that may be one ([takesSite]); else null.
             */
            fun originUrl(site: String): HttpUrl? = site.trim().toHttpUrlOrNull()?.takeIf { isOrigin(it) && takesSite(it.host) }

            /**
             * Whether [host] may be a local Moodle's, whose certificate goes unverified: not NTUST's, not
             * TigerDuck's (the backend and the pin document among them), and no built-in pin set's.
             */
            fun takesSite(host: String): Boolean {
                val name = pinHostName(host)
                if (REFUSED_DOMAINS.any { name == it || name.endsWith(".$it") }) return false
                return BuiltInPins.sets.matching(name) == null
            }

            private val REFUSED_DOMAINS = listOf("ntust.edu.tw", "tigerduck.app")

            private fun isOrigin(url: HttpUrl): Boolean =
                url.scheme == "https" && url.username.isEmpty() && url.password.isEmpty() &&
                    url.encodedPath == "/" && url.encodedQuery == null && url.encodedFragment == null
        }
    }

    /** The local Moodle in use, or null for NTUST's: always null in a release build. */
    @Volatile
    var local: LocalMoodle? = null
        private set

    /**
     * Points the app at [moodle], or at NTUST's with null. Called once, as the process starts, by
     * the debug build's provider (and by tests); see the class.
     */
    internal fun setLocalMoodle(moodle: LocalMoodle?) {
        local = moodle
    }

    private val ntust: HttpUrl = "$NTUST_ORIGIN/".toHttpUrl()

    private val site: HttpUrl get() = local?.origin ?: ntust

    /** `https://` and the host, with the port when it is not 443; no trailing slash. */
    val origin: String get() = originOf(site)

    /** The host, with `:port` when it is not 443: what follows `https://` in [origin]. */
    val authority: String get() = origin.removePrefix("https://")

    val host: String get() = site.host

    val port: Int get() = site.port

    /** [url] as an origin, as [origin] writes one. */
    fun originOf(url: HttpUrl): String =
        HttpUrl.Builder().scheme("https").host(url.host).port(url.port).build().toString().removeSuffix("/")

    /** Whether [url] is the site's very origin: https, its host in any case, and its port (443 for NTUST's). */
    fun isSite(url: HttpUrl): Boolean = url.scheme == "https" && url.host.equals(host, ignoreCase = true) && url.port == port

    fun isSite(url: String): Boolean = url.toHttpUrlOrNull()?.let(::isSite) == true

    /**
     * Whether [url] is https on the site: on NTUST's host at any port, as the NTUST checks took it;
     * on a local site's exact origin.
     */
    fun isOnSite(url: HttpUrl): Boolean {
        if (url.scheme != "https" || url.host.lowercase() != host) return false
        val local = local ?: return true
        return url.port == local.origin.port
    }

    fun isOnSite(url: String): Boolean = url.toHttpUrlOrNull()?.let(::isOnSite) == true

    /**
     * [isOnSite] for [url], which `java.net.URI` read as [uri]: on NTUST's site by the URI's own
     * scheme and host, as a release build has always read a member's picture; on a local site by
     * OkHttp's reading, the site's own, whose IPv6 host is unbracketed.
     */
    fun isOnSite(uri: java.net.URI, url: String): Boolean =
        if (local == null) uri.scheme?.lowercase() == "https" && uri.host?.lowercase() == NTUST_HOST else isOnSite(url)

    /** Whether [host] is the site's host, whatever the scheme and port. Never for sending a token. */
    fun isHost(host: String?): Boolean = host != null && host.equals(this.host, ignoreCase = true)

    /** Whether [url] is on a local Moodle the app is pointed at. */
    fun isLocal(url: HttpUrl): Boolean = local != null && isSite(url)

    fun isLocal(url: String): Boolean = url.toHttpUrlOrNull()?.let(::isLocal) == true

    /** Whether [host] is a local Moodle's host, whatever the port. */
    fun isLocalHost(host: String?): Boolean = local != null && isHost(host)

    /**
     * Whether a request to [host] goes as the Moodle app: NTUST's by the host's ending, as it always
     * went; a local site's by its host alone.
     */
    fun takesMoodleAppAgent(host: String): Boolean = if (local != null) isHost(host) else host.endsWith(NTUST_HOST)

    /** The applied local site's origin, whose certificate goes unverified; null without one, and in a release build. */
    fun unverifiedOrigin(): UnverifiedOrigin? = local?.let { UnverifiedOrigin(it.origin.host, it.origin.port) }

    /**
     * Whether a WebView may go past a certificate error at [url]: https at [origin]'s very host and
     * port, a host no pin set in force covers ([pinned]: the built-in sets and a signed document's,
     * as the app's TLS reads them). [origin] is the applied site's ([unverifiedOrigin]), or the one the
     * Moodle backend page's sign-in opens before it is applied.
     *
     * WebView remembers a certificate it went past by host, not by port, so the same certificate on
     * another port of that host is accepted there too without asking again.
     */
    fun mayProceedPast(url: String?, origin: UnverifiedOrigin?, pinned: (host: String) -> Boolean): Boolean {
        val page = url?.toHttpUrlOrNull()?.takeIf { it.scheme == "https" } ?: return false
        return origin?.matches(page.host, page.port) == true && !pinned(page.host)
    }

    /** Whether [token] may go to the site: on a local site its own token alone; on NTUST's any. */
    fun ownsToken(token: String): Boolean = local?.let { token == it.token } ?: true
}
