package org.ntust.app.tigerduck.network.moodle

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.util.concurrent.ConcurrentHashMap

/**
 * Where Moodle is, the one home of its address: NTUST's site, which a release build always uses,
 * or, in a debug build, a developer's own Moodle ([local]), with the web service token and private
 * token injected for it. Only the debug source set points the app elsewhere (its
 * `DebugMoodleReceiver`, applied at each start by `DebugMoodleSiteProvider`); a release build has
 * no caller of the switch, which `MoodleSiteSwitchSourcesTest` holds.
 *
 * A token goes to its own site alone. Whatever attaches a token or a private key reads the whole
 * origin with [isSite] (scheme, host and port), so neither goes to another port or service of the
 * same host; and a request carries a token only while it is the site's own ([ownsToken]), so a
 * switch while a call is under way sends neither site the other's. [isHost] reads a host alone,
 * for where only a host is at hand, and decides no more than where a page opens.
 */
object MoodleSite {
    const val NTUST_ORIGIN = "https://moodle2.ntust.edu.tw"
    const val NTUST_HOST = "moodle2.ntust.edu.tw"

    /**
     * A developer's local Moodle: its [origin], an https address with nothing after the host and
     * port, and the [token] and [privateToken] injected for it. Both are secrets, so [toString]
     * names the site alone.
     */
    class LocalMoodle(val origin: HttpUrl, val token: String, val privateToken: String?) {
        init {
            require(isOrigin(origin)) { "not an https origin" }
            require(token.isNotBlank()) { "no token" }
        }

        override fun toString(): String = "LocalMoodle(${originOf(origin)})"

        companion object {
            /** [site] with its tokens, or null when [site] is not an https origin or [token] is blank. */
            fun of(site: String, token: String, privateToken: String?): LocalMoodle? {
                val origin = site.trim().toHttpUrlOrNull()?.takeIf(::isOrigin) ?: return null
                if (token.isBlank()) return null
                return LocalMoodle(origin, token, privateToken?.takeIf { it.isNotBlank() })
            }

            private fun isOrigin(url: HttpUrl): Boolean =
                url.scheme == "https" && url.username.isEmpty() && url.password.isEmpty() &&
                    url.encodedPath == "/" && url.encodedQuery == null && url.encodedFragment == null
        }
    }

    /** The local Moodle in use, or null for NTUST's: always null in a release build. */
    @Volatile
    var local: LocalMoodle? = null
        private set

    /** Local tokens this process held before a switch away from them: no site takes one again. */
    private val retired: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** Points the app at [moodle], or back at NTUST's with null. Debug builds only; see the class. */
    @Synchronized
    internal fun setLocalMoodle(moodle: LocalMoodle?) {
        local?.token?.takeIf { it != moodle?.token }?.let(retired::add)
        moodle?.token?.let(retired::remove)
        local = moodle
    }

    private val ntust: HttpUrl = "$NTUST_ORIGIN/".toHttpUrl()

    private val site: HttpUrl get() = local?.origin ?: ntust

    /** `https://` and the host, with the port when it is not 443; no trailing slash. */
    val origin: String get() = originOf(site)

    val host: String get() = site.host

    val port: Int get() = site.port

    /** [url] as an origin, as [origin] writes one. */
    fun originOf(url: HttpUrl): String =
        HttpUrl.Builder().scheme("https").host(url.host).port(url.port).build().toString().removeSuffix("/")

    /** Whether [url] is on the site: https, its host in any case, and its port. */
    fun isSite(url: HttpUrl): Boolean = url.scheme == "https" && url.host.equals(host, ignoreCase = true) && url.port == port

    fun isSite(url: String): Boolean = url.toHttpUrlOrNull()?.let(::isSite) == true

    /** Whether [host] is the site's host, whatever the scheme and port. Never for sending a token. */
    fun isHost(host: String?): Boolean = host != null && host.equals(this.host, ignoreCase = true)

    /** Whether [url] is on a local Moodle the app is pointed at. */
    fun isLocal(url: HttpUrl): Boolean = local != null && isSite(url)

    /**
     * Whether [token] may go to the site now: on a local site its own token alone; on NTUST's any
     * token but one a local site held. A token read before a switch is refused after it, as an
     * invalid one, which the caller renews for the site it now goes to.
     */
    fun ownsToken(token: String): Boolean = local.let { if (it != null) token == it.token else token !in retired }
}
