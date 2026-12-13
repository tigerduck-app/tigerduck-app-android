package org.ntust.app.tigerduck.network.moodle

import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.After
import org.junit.Assert.assertThrows
import org.junit.Test
import org.ntust.app.tigerduck.shared.tls.PinPolicy
import org.ntust.app.tigerduck.shared.tls.PinnedTrustManager
import org.ntust.app.tigerduck.shared.tls.TrustedLeaf
import java.security.cert.CertificateException
import javax.net.ssl.SSLContext
import javax.net.ssl.X509ExtendedTrustManager

/**
 * The app's trust as NetworkModule wires it ([MoodleSite.trustedLeaf] as the one exception): in a
 * release-shaped state, with no local Moodle, a self-signed chain is refused at every host and
 * port; a local Moodle with no pin changes nothing; only its pinned leaf at its origin passes.
 */
class LocalLeafTrustTest {

    private val selfSigned = HeldCertificate.Builder().commonName("moodle-dev").build()
    private val root = HeldCertificate.Builder().certificateAuthority(0).commonName("Test Root").build()

    /** The platform's trust as a JVM test has it: one root, which signed none of the above. */
    private val platform = HandshakeCertificates.Builder().addTrustedCertificate(root.certificate).build().trustManager as X509ExtendedTrustManager

    private val trust = PinnedTrustManager(
        platform = platform,
        validator = { chain, authType, _ -> platform.checkServerTrusted(chain, authType); chain.toList() },
        policy = { PinPolicy(appVersion = 1) },
        onMismatch = {},
        localLeaf = MoodleSite::trustedLeaf,
    )

    @After
    fun backToNtust() = MoodleSite.setLocalMoodle(null)

    /** A handshake's check of [selfSigned] as [host]:[port] serves it. */
    private fun check(host: String, port: Int) {
        val engine = SSLContext.getInstance("TLS").apply { init(null, null, null) }.createSSLEngine(host, port)
        trust.checkServerTrusted(arrayOf(selfSigned.certificate), "RSA", engine)
    }

    private val places = listOf("192.168.1.20" to 8443, "localhost" to 8443, "moodle2.ntust.edu.tw" to 443, "api.tigerduck.app" to 443)

    @Test
    fun `with no local Moodle, as in a release build, a self-signed chain is refused everywhere`() {
        places.forEach { (host, port) -> assertThrows("$host:$port", CertificateException::class.java) { check(host, port) } }
    }

    @Test
    fun `a local Moodle with no pin changes nothing`() {
        MoodleSite.setLocalMoodle(MoodleSite.LocalMoodle.of("https://192.168.1.20:8443", "t", "p"))

        places.forEach { (host, port) -> assertThrows("$host:$port", CertificateException::class.java) { check(host, port) } }
    }

    @Test
    fun `a pinned local Moodle's leaf passes at its origin alone`() {
        MoodleSite.setLocalMoodle(MoodleSite.LocalMoodle.of("https://192.168.1.20:8443", "t", "p", TrustedLeaf.sha256Of(selfSigned.certificate)))

        check("192.168.1.20", 8443)
        assertThrows(CertificateException::class.java) { check("192.168.1.20", 443) }
        assertThrows(CertificateException::class.java) { check("192.168.1.21", 8443) }
    }
}
