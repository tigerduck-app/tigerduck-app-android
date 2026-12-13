package org.ntust.app.tigerduck.shared.tls

import okhttp3.internal.tls.OkHostnameVerifier
import java.security.MessageDigest
import java.security.cert.Certificate
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.SSLSession

/**
 * A debug build's one exception to certificate trust: the leaf certificate whose DER's SHA-256 is
 * [sha256], at exactly [host]:[port], over TLS. It lets a developer's own Moodle on an IP address
 * be reached with the certificate it made itself, trusted on first use, with no CA.
 *
 * [PinnedTrustManager] takes it only where the platform refused the chain and no pin set covers
 * the host, and [TrustedLeafHostnameVerifier] only where the name check failed: each for that host
 * and port alone, and only for that leaf, not the chain or an intermediate. Only a debug build
 * hands one over (the app's `MoodleSite`, set as its debug provider starts the process), so in a
 * release build the source is always null and nothing changes.
 */
class TrustedLeaf(host: String, val port: Int, val sha256: String) {
    /** As the pin matcher names hosts: lower case, no trailing dot. */
    val host: String = pinHostName(host)

    init {
        require(isSha256(sha256)) { "not a SHA-256 in lowercase hex" }
    }

    /** Whether [leaf], served by [host]:[port], is this one. */
    fun trusts(host: String?, port: Int, leaf: Certificate?): Boolean =
        host != null && pinHostName(host) == this.host && port == this.port && leaf != null && sha256Of(leaf) == sha256

    override fun toString(): String = "TrustedLeaf($host:$port)"

    companion object {
        private val SHA256_HEX = Regex("[0-9a-f]{64}")

        fun isSha256(text: String): Boolean = SHA256_HEX.matches(text)

        /** The SHA-256 of [certificate]'s DER, in lowercase hex: what a pin is written as. */
        fun sha256Of(certificate: Certificate): String =
            MessageDigest.getInstance("SHA-256").digest(certificate.encoded).joinToString("") { "%02x".format(it) }
    }
}

/**
 * OkHttp's own name check, and past it the [TrustedLeaf] [trusted] gives: a session at its host and
 * port whose leaf is the pinned one passes though the certificate names another host, as a
 * self-made one on an IP address does. Every other session is OkHttp's to answer.
 */
class TrustedLeafHostnameVerifier(
    private val trusted: () -> TrustedLeaf?,
    private val names: HostnameVerifier = OkHostnameVerifier,
) : HostnameVerifier {
    override fun verify(hostname: String, session: SSLSession): Boolean {
        if (names.verify(hostname, session)) return true
        val pin = trusted() ?: return false
        val leaf = runCatching { session.peerCertificates.firstOrNull() }.getOrNull()
        return pin.trusts(hostname, session.peerPort, leaf)
    }
}
