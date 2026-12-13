package org.ntust.app.tigerduck.network.moodle

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.ntust.app.tigerduck.shared.tls.BuiltInPins
import org.ntust.app.tigerduck.shared.tls.TrustedLeaf
import org.ntust.app.tigerduck.shared.tls.matching
import org.ntust.app.tigerduck.shared.tls.pinHostName
import java.security.cert.X509Certificate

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
 * A local site may keep the SHA-256 of its own leaf certificate ([LocalMoodle.certSha256]), trusted
 * on first use: the one exception to certificate trust, for that origin and that leaf alone
 * ([trustedLeaf], which the app's TLS and its WebViews read). Never for NTUST's hosts, TigerDuck's,
 * or a host a built-in pin set covers ([LocalMoodle.of] refuses it). Null in a release build.
 */
object MoodleSite {
    const val NTUST_ORIGIN = "https://moodle2.ntust.edu.tw"
    const val NTUST_HOST = "moodle2.ntust.edu.tw"

    /**
     * A developer's local Moodle: its [origin], an https address with nothing after the host and
     * port, the [token] and [privateToken] kept for it, and the SHA-256 of the leaf certificate it
     * serves, when the developer chose to trust it ([certSha256], 64 lowercase hex). The tokens are
     * secrets, so [toString] names the site alone.
     */
    class LocalMoodle(val origin: HttpUrl, val token: String, val privateToken: String?, val certSha256: String? = null) {
        init {
            require(isOrigin(origin)) { "not an https origin" }
            require(token.isNotBlank()) { "no token" }
            require(certSha256 == null || TrustedLeaf.isSha256(certSha256) && takesPin(origin.host)) { "not a pin this site may keep" }
        }

        override fun toString(): String = "LocalMoodle(${originOf(origin)})"

        companion object {
            /**
             * [site] with its tokens and [certSha256], or null when [site] is not an https origin,
             * [token] is blank, or [certSha256] is not 64 lowercase hex or names a site no pin is
             * taken for ([takesPin]).
             */
            fun of(site: String, token: String, privateToken: String?, certSha256: String? = null): LocalMoodle? {
                val origin = originUrl(site) ?: return null
                if (token.isBlank()) return null
                if (certSha256 != null && !(TrustedLeaf.isSha256(certSha256) && takesPin(origin.host))) return null
                return LocalMoodle(origin, token.trim(), privateToken?.trim()?.takeIf { it.isNotEmpty() }, certSha256)
            }

            /** Whether [host] may have a pinned leaf: not NTUST's, not TigerDuck's, and no built-in pin set's. */
            fun takesPin(host: String): Boolean {
                val name = pinHostName(host)
                if (NO_PIN_DOMAINS.any { name == it || name.endsWith(".$it") }) return false
                return BuiltInPins.sets.matching(name) == null
            }

            /** NTUST's hosts, and TigerDuck's own, the backend among them. */
            private val NO_PIN_DOMAINS = listOf("ntust.edu.tw", "tigerduck.app")

            /** [site] as a local Moodle's origin: https, with no user, path, query or fragment; else null. */
            fun originUrl(site: String): HttpUrl? = site.trim().toHttpUrlOrNull()?.takeIf(::isOrigin)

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
    fun isOnSite(url: HttpUrl): Boolean = isOnSite(url.scheme, url.host, url.port)

    fun isOnSite(url: String): Boolean = url.toHttpUrlOrNull()?.let(::isOnSite) == true

    /** [isOnSite] by parts, as `java.net.URI` gives them: [port] -1 for the scheme's own. */
    fun isOnSite(scheme: String?, host: String?, port: Int): Boolean {
        if (scheme?.lowercase() != "https" || host?.lowercase() != this.host) return false
        val local = local ?: return true
        return (if (port == -1) 443 else port) == local.origin.port
    }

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

    /** The applied local site's pinned leaf, at its host and port; null without one, and in a release build. */
    fun trustedLeaf(): TrustedLeaf? = local?.let { moodle -> moodle.certSha256?.let { TrustedLeaf(moodle.origin.host, moodle.origin.port, it) } }

    /**
     * Whether a WebView may go past a certificate error at [url] served with [leaf]: https at
     * [trusted]'s very host and port, and [leaf] its pinned one. [trusted] is the applied site's
     * ([trustedLeaf]), or a pin the Moodle backend page's sign-in has before it is applied.
     */
    fun mayProceedPast(url: String?, leaf: X509Certificate?, trusted: TrustedLeaf? = trustedLeaf()): Boolean {
        val page = url?.toHttpUrlOrNull()?.takeIf { it.scheme == "https" } ?: return false
        return trusted?.trusts(page.host, page.port, leaf) == true
    }

    /** Whether [token] may go to the site: on a local site its own token alone; on NTUST's any. */
    fun ownsToken(token: String): Boolean = local?.let { token == it.token } ?: true
}
