package org.ntust.app.tigerduck.shared.tls

import okhttp3.internal.tls.OkHostnameVerifier
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.SSLSession

/**
 * A debug build's one exception to certificate verification: a developer's own Moodle at exactly
 * [host]:[port], over TLS, whose certificate is not verified, so one it made itself, on an IP
 * address, needs no CA (Sam, 2026-12-13). Only the app's debug provider sets the local Moodle it
 * comes from (`MoodleSite.unverifiedOrigin`), and only a debug build hands a source of it over at
 * all, so a release build's TLS is untouched.
 *
 * [PinnedTrustManager] takes it only where the platform refused the chain and no pin set covers the
 * host, and [UnverifiedOriginHostnameVerifier] only where OkHttp's name check failed and no pin set
 * covers the host: each at this host and port. The port is the TCP peer's, as the TLS session gives
 * it, not the URL's: behind an HTTP proxy the check sees the proxy's port, so it fails closed there,
 * unless the proxy's port is the site's, when every port of that host through the proxy passes.
 *
 * WebView (`MoodleSite.mayProceedPast`) remembers a certificate it went past by host, not by port,
 * so the same certificate on another port of that host is accepted there too.
 */
class UnverifiedOrigin(host: String, val port: Int) {
    /** As the pin matcher names hosts: lower case, no trailing dot. */
    val host: String = pinHostName(host)

    /** Whether [host]:[port] is this origin. */
    fun matches(host: String?, port: Int): Boolean = host != null && pinHostName(host) == this.host && port == this.port

    override fun toString(): String = "UnverifiedOrigin($host:$port)"
}

/**
 * OkHttp's own name check, and past it the [UnverifiedOrigin] [origin] gives: a session at its host
 * and port passes though the certificate names another host, unless a pin set covers the host
 * ([pinned]). Installed only where a debug build gives an origin source ([PinnedTrustManager]), one
 * for all the clients of a [PinnedTls], so they still share connections; every other client keeps
 * OkHttp's own [OkHostnameVerifier].
 */
class UnverifiedOriginHostnameVerifier(
    private val origin: () -> UnverifiedOrigin?,
    private val pinned: (host: String) -> Boolean,
) : HostnameVerifier {
    override fun verify(hostname: String, session: SSLSession): Boolean {
        if (OkHostnameVerifier.verify(hostname, session)) return true
        if (pinned(hostname)) return false
        return origin()?.matches(hostname, session.peerPort) == true
    }
}
