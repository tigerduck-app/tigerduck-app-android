package org.ntust.app.tigerduck.network.moodle

import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.After
import org.junit.Assert.assertThrows
import org.junit.Test
import org.ntust.app.tigerduck.shared.tls.PinPolicy
import org.ntust.app.tigerduck.shared.tls.PinnedTrustManager
import java.security.cert.CertificateException
import javax.net.ssl.SSLContext
import javax.net.ssl.X509ExtendedTrustManager

/**
 * The app's trust as a debug build's NetworkModule wires it ([MoodleSite.unverifiedOrigin] as the
 * one exception): with no local Moodle a self-signed chain is refused everywhere, as in a release
 * build; with one, its exact origin takes any certificate, and nothing else does, NTUST's and
 * TigerDuck's hosts above all.
 */
class LocalOriginTrustTest {

    private val selfSigned = HeldCertificate.Builder().commonName("moodle-dev").build()
    private val root = HeldCertificate.Builder().certificateAuthority(0).commonName("Test Root").build()

    /** The platform's trust as a JVM test has it: one root, which signed none of the above. */
    private val platform = HandshakeCertificates.Builder().addTrustedCertificate(root.certificate).build().trustManager as X509ExtendedTrustManager

    private val trust = PinnedTrustManager(
        platform = platform,
        validator = { chain, authType, _ -> platform.checkServerTrusted(chain, authType); chain.toList() },
        policy = { PinPolicy(appVersion = 1) },
        onMismatch = {},
        unverifiedOrigin = MoodleSite::unverifiedOrigin,
    )

    @After
    fun backToNtust() = MoodleSite.setLocalMoodle(null)

    /** A handshake's check of [selfSigned] as [host]:[port] serves it. */
    private fun check(host: String, port: Int) {
        val engine = SSLContext.getInstance("TLS").apply { init(null, null, null) }.createSSLEngine(host, port)
        trust.checkServerTrusted(arrayOf(selfSigned.certificate), "RSA", engine)
    }

    private fun refused(host: String, port: Int) = assertThrows("$host:$port", CertificateException::class.java) { check(host, port) }

    private val elsewhere = listOf(
        "192.168.1.20" to 8443, "localhost" to 8443,
        "moodle2.ntust.edu.tw" to 443, "moodle2.ntust.edu.tw" to 8443,
        "api.tigerduck.app" to 443, "api.tigerduck.app" to 8443,
    )

    @Test
    fun `with no local Moodle, as in a release build, a self-signed chain is refused everywhere`() {
        elsewhere.forEach { (host, port) -> refused(host, port) }
    }

    @Test
    fun `a local Moodle's exact origin takes any certificate, and no other place does`() {
        MoodleSite.setLocalMoodle(MoodleSite.LocalMoodle.of("https://192.168.1.20:8443", "t", "p"))

        check("192.168.1.20", 8443)
        refused("192.168.1.20", 443)
        refused("192.168.1.21", 8443)
        refused("localhost", 8443)
        refused("moodle2.ntust.edu.tw", 443)
        refused("moodle2.ntust.edu.tw", 8443)
        refused("api.tigerduck.app", 443)
        refused("api.tigerduck.app", 8443)
    }
}
